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

// Derived from AOSP frameworks/base/core/java/android/security/net/config/NetworkSecurityConfigProvider.java @ android-15.0.0_r36
package android.security.net.config;

import android.content.Context;
import com.android.okhttp.internal.tls.OkHostnameVerifier;
import java.security.Provider;
import javax.net.ssl.HttpsURLConnection;

/**
 * The provider of the app's {@code PKIX} trust manager factory: {@link RootTrustManager}s of
 * the app's config, so the default {@code SSLContext} and every context initialized with the
 * default trust managers follow it. Android inserts it first in the provider list in
 * {@link #install}; Droiduin lists it in its {@code java.security} before every provider that
 * offers PKIX, as the JDK makes listed providers without making the whole list first (see
 * {@code droiduin.app.Launcher}), and {@link #install} makes the app's config the default one
 * and the process's {@link libcore.net.NetworkSecurityPolicy}. It also makes Android's
 * default hostname verifier (OkHttp's, libcore's {@code HttpsURLConnection}) the JDK's
 * default: the JDK's own refuses every host, which apps that verify a session themselves
 * (pinning libraries' handshake listeners) take for a spoofed server.
 */
public final class NetworkSecurityConfigProvider extends Provider {
    private static final String PREFIX =
            NetworkSecurityConfigProvider.class.getPackage().getName() + ".";

    public NetworkSecurityConfigProvider() {
        super("AndroidNSSP", "1.0", "Android Network Security Policy Provider");
        put("TrustManagerFactory.PKIX", PREFIX + "RootTrustManagerFactorySpi");
        put("Alg.Alias.TrustManagerFactory.X509", "PKIX");
    }

    public static void install(Context context) {
        ApplicationConfig config = new ApplicationConfig(new ManifestConfigSource(context));
        ApplicationConfig.setDefaultInstance(config);
        libcore.net.NetworkSecurityPolicy.setInstance(new ConfigNetworkSecurityPolicy(config));
        HttpsURLConnection.setDefaultHostnameVerifier(OkHostnameVerifier.INSTANCE);
    }
}
