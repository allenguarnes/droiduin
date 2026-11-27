package com.example.tls.okhttp;

import com.squareup.okhttp.OkHttpClient;
import com.squareup.okhttp.Request;
import com.squareup.okhttp.Response;
import com.squareup.okhttp.internal.Platform;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.X509TrustManager;

/**
 * okhttp/'s Runner for OkHttp 2 (com.squareup.okhttp: Google Keep, Moon+ Reader), whose
 * Android platform is chosen by com.android.org.conscrypt.OpenSSLSocketImpl and uses its
 * hidden methods. The trust manager is the factory's own here.
 */
public final class Runner {
    private Runner() {}

    public static String fetch(String url, SSLSocketFactory factory, X509TrustManager trust)
            throws Exception {
        OkHttpClient client = new OkHttpClient();
        client.setSslSocketFactory(factory);
        Response response = client.newCall(new Request.Builder().url(url).build()).execute();
        return "platform=" + Platform.get().getClass().getSimpleName() + " protocol="
                + response.protocol() + " body=" + response.body().string();
    }
}
