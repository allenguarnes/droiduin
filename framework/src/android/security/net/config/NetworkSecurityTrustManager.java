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
 * also checks the endpoint and algorithm constraints the handshake asks for. The pins are
 * checked against chains built from the leaf as {@code TrustManagerImpl}'s
 * {@code checkTrustedRecursive} does: each certificate's issuer a presented certificate or an
 * anchor whose key verifies its signature, ending at an anchor; pinning passes when one such
 * chain holds a pinned key. (Walking the presented list in order instead would let a server
 * add the pinned intermediate beside an unrelated chain the validator accepted.)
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
        return pinnedChain(certs);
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
        pinnedChain(certs);
    }

    /** The most chains {@link #trustedChains} builds, and their longest. */
    private static final int MAX_CHAINS = 16;
    private static final int MAX_LENGTH = 10;

    /**
     * The first trusted chain (see the class docs) that passes the pins (the first one when
     * nothing is pinned).
     */
    private List<X509Certificate> pinnedChain(X509Certificate[] certs)
            throws CertificateException {
        List<List<X509Certificate>> chains = new ArrayList<>();
        List<X509Certificate> chain = new ArrayList<>();
        if (certs.length > 0) {
            chain.add(certs[0]);
            trustedChains(chain, certs, chains);
        }
        if (chains.isEmpty()) {
            throw new CertificateException("Trust anchor for certification path not found.");
        }
        CertificateException failed = null;
        for (List<X509Certificate> candidate : chains) {
            try {
                checkPins(candidate);
                return candidate;
            } catch (CertificateException e) {
                failed = e;
            }
        }
        throw failed;
    }

    /**
     * Adds to {@code chains} every trusted chain that continues {@code chain} (leaf first):
     * ending at its last certificate when that is an anchor, or at the anchor that issued it,
     * or going on through a presented certificate whose key verifies its signature.
     */
    private void trustedChains(List<X509Certificate> chain, X509Certificate[] certs,
            List<List<X509Certificate>> chains) {
        if (chains.size() >= MAX_CHAINS) {
            return;
        }
        X509Certificate cert = chain.get(chain.size() - 1);
        TrustAnchor anchor = mNetworkSecurityConfig.findTrustAnchorBySubjectAndPublicKey(cert);
        if (anchor != null) {
            List<X509Certificate> found = new ArrayList<>(chain);
            found.set(found.size() - 1, anchor.certificate);
            chains.add(found);
            return;
        }
        anchor = mNetworkSecurityConfig.findTrustAnchorByIssuerAndSignature(cert);
        if (anchor != null) {
            List<X509Certificate> found = new ArrayList<>(chain);
            found.add(anchor.certificate);
            chains.add(found);
        }
        if (chain.size() >= MAX_LENGTH) {
            return;
        }
        for (X509Certificate next : certs) {
            if (chain.contains(next)
                    || !next.getSubjectX500Principal().equals(cert.getIssuerX500Principal())) {
                continue;
            }
            try {
                cert.verify(next.getPublicKey());
            } catch (GeneralSecurityException e) {
                continue;
            }
            chain.add(next);
            trustedChains(chain, certs, chains);
            chain.remove(chain.size() - 1);
        }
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
