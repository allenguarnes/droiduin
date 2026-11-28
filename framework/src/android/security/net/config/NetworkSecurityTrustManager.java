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

// Derived from AOSP frameworks/base/core/java/android/security/net/config/NetworkSecurityTrustManager.java @ android-15.0.0_r36
package android.security.net.config;

import android.util.ArrayMap;
import java.io.IOException;
import java.net.Socket;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509ExtendedTrustManager;

/**
 * {@link X509ExtendedTrustManager} that implements the trust anchor and pinning for a
 * given {@link NetworkSecurityConfig}.
 *
 * <p>Where Android delegates path validation to Conscrypt's {@code TrustManagerImpl}, this one
 * delegates it to the JDK's PKIX trust manager over the config's anchors (through
 * {@code droiduin.security.TrustProvider}, which takes Android's key exchange names), which
 * also checks the endpoint and algorithm constraints the handshake asks for. The trusted chain
 * the pins are checked against is the presented chain up to the first certificate that is an
 * anchor, or that an anchor issued (with that anchor), as {@code TrustManagerImpl} builds it.
 */
public class NetworkSecurityTrustManager extends X509ExtendedTrustManager {
    private final X509ExtendedTrustManager mDelegate;
    private final NetworkSecurityConfig mNetworkSecurityConfig;
    private final Object mIssuersLock = new Object();

    private X509Certificate[] mIssuers;

    public NetworkSecurityTrustManager(NetworkSecurityConfig config) {
        if (config == null) {
            throw new NullPointerException("config must not be null");
        }
        mNetworkSecurityConfig = config;
        try {
            KeyStore store = KeyStore.getInstance("PKCS12");
            store.load(null, null);
            int i = 0;
            for (TrustAnchor anchor : config.getTrustAnchors()) {
                store.setCertificateEntry("anchor" + i++, anchor.certificate);
            }
            TrustManagerFactory factory = TrustManagerFactory.getInstance("PKIX", "DroiduinTrust");
            factory.init(store);
            X509ExtendedTrustManager delegate = null;
            for (TrustManager tm : factory.getTrustManagers()) {
                if (tm instanceof X509ExtendedTrustManager x) {
                    delegate = x;
                    break;
                }
            }
            if (delegate == null) {
                throw new GeneralSecurityException("No X509ExtendedTrustManager for PKIX");
            }
            mDelegate = delegate;
        } catch (GeneralSecurityException | IOException e) {
            throw new RuntimeException(e);
        }
    }

    @Override
    public void checkClientTrusted(X509Certificate[] chain, String authType)
            throws CertificateException {
        mDelegate.checkClientTrusted(chain, authType);
    }

    @Override
    public void checkClientTrusted(X509Certificate[] certs, String authType, Socket socket)
            throws CertificateException {
        mDelegate.checkClientTrusted(certs, authType, socket);
    }

    @Override
    public void checkClientTrusted(X509Certificate[] certs, String authType, SSLEngine engine)
            throws CertificateException {
        mDelegate.checkClientTrusted(certs, authType, engine);
    }

    @Override
    public void checkServerTrusted(X509Certificate[] certs, String authType)
            throws CertificateException {
        checkServerTrusted(certs, authType, (String) null);
    }

    @Override
    public void checkServerTrusted(X509Certificate[] certs, String authType, Socket socket)
            throws CertificateException {
        checkAnchors();
        mDelegate.checkServerTrusted(certs, authType, socket);
        checkPins(certs);
    }

    @Override
    public void checkServerTrusted(X509Certificate[] certs, String authType, SSLEngine engine)
            throws CertificateException {
        checkAnchors();
        mDelegate.checkServerTrusted(certs, authType, engine);
        checkPins(certs);
    }

    /**
     * Hostname aware version of {@link #checkServerTrusted(X509Certificate[], String)}.
     * This interface is used by conscrypt and android.net.http.X509TrustManagerExtensions do not
     * modify without modifying those callers.
     */
    public List<X509Certificate> checkServerTrusted(X509Certificate[] certs, String authType,
            String host) throws CertificateException {
        checkAnchors();
        mDelegate.checkServerTrusted(certs, authType);
        List<X509Certificate> trustedChain = trustedChain(certs);
        checkPins(trustedChain);
        return trustedChain;
    }

    /** No anchors trusts nothing (the JDK's validator can't be made without any). */
    private void checkAnchors() throws CertificateException {
        if (mNetworkSecurityConfig.getTrustAnchors().isEmpty()) {
            throw new CertificateException("Trust anchor for certification path not found.");
        }
    }

    private void checkPins(X509Certificate[] certs) throws CertificateException {
        PinSet pinSet = mNetworkSecurityConfig.getPins();
        if (pinSet.pins.isEmpty() || System.currentTimeMillis() > pinSet.expirationTime) {
            return;
        }
        checkPins(trustedChain(certs));
    }

    /** The validated chain, leaf first, ending in its trust anchor's certificate. */
    private List<X509Certificate> trustedChain(X509Certificate[] certs)
            throws CertificateException {
        List<X509Certificate> chain = new ArrayList<>(certs.length + 1);
        for (X509Certificate cert : certs) {
            TrustAnchor anchor = mNetworkSecurityConfig.findTrustAnchorBySubjectAndPublicKey(cert);
            if (anchor != null) {
                chain.add(anchor.certificate);
                return chain;
            }
            chain.add(cert);
            anchor = mNetworkSecurityConfig.findTrustAnchorByIssuerAndSignature(cert);
            if (anchor != null) {
                chain.add(anchor.certificate);
                return chain;
            }
        }
        throw new CertificateException("Trust anchor for certification path not found.");
    }

    private void checkPins(List<X509Certificate> chain) throws CertificateException {
        PinSet pinSet = mNetworkSecurityConfig.getPins();
        if (pinSet.pins.isEmpty()
                || System.currentTimeMillis() > pinSet.expirationTime
                || !isPinningEnforced(chain)) {
            return;
        }
        Set<String> pinAlgorithms = pinSet.getPinAlgorithms();
        Map<String, MessageDigest> digestMap = new ArrayMap<String, MessageDigest>(
                pinAlgorithms.size());
        for (int i = chain.size() - 1; i >= 0 ; i--) {
            X509Certificate cert = chain.get(i);
            byte[] encodedSPKI = cert.getPublicKey().getEncoded();
            for (String algorithm : pinAlgorithms) {
                MessageDigest md = digestMap.get(algorithm);
                if (md == null) {
                    try {
                        md = MessageDigest.getInstance(algorithm);
                    } catch (GeneralSecurityException e) {
                        throw new RuntimeException(e);
                    }
                    digestMap.put(algorithm, md);
                }
                if (pinSet.pins.contains(new Pin(algorithm, md.digest(encodedSPKI)))) {
                    return;
                }
            }
        }

        // TODO: Throw a subclass of CertificateException which indicates a pinning failure.
        throw new CertificateException("Pin verification failed");
    }

    private boolean isPinningEnforced(List<X509Certificate> chain) throws CertificateException {
        if (chain.isEmpty()) {
            return false;
        }
        X509Certificate anchorCert = chain.get(chain.size() - 1);
        TrustAnchor chainAnchor =
                mNetworkSecurityConfig.findTrustAnchorBySubjectAndPublicKey(anchorCert);
        if (chainAnchor == null) {
            throw new CertificateException("Trusted chain does not end in a TrustAnchor");
        }
        return !chainAnchor.overridesPins;
    }

    @Override
    public X509Certificate[] getAcceptedIssuers() {
        synchronized (mIssuersLock) {
            if (mIssuers == null) {
                Set<TrustAnchor> anchors = mNetworkSecurityConfig.getTrustAnchors();
                X509Certificate[] issuers = new X509Certificate[anchors.size()];
                int i = 0;
                for (TrustAnchor anchor : anchors) {
                    issuers[i++] = anchor.certificate;
                }
                mIssuers = issuers;
            }
            return mIssuers.clone();
        }
    }
}
