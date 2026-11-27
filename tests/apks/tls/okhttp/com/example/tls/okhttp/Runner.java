package com.example.tls.okhttp;

import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.X509TrustManager;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.internal.platform.Platform;

/**
 * One GET through OkHttp, compiled once against each OkHttp version the probe carries (3.12,
 * 4.x, 5.x: the same source compiles against all three) and loaded in a class loader of that
 * version's own. Reports the platform OkHttp picked, the protocol of the response and its
 * body (the server's own account of the protocol).
 */
public final class Runner {
    private Runner() {}

    public static String fetch(String url, SSLSocketFactory factory, X509TrustManager trust)
            throws Exception {
        OkHttpClient client = new OkHttpClient.Builder().sslSocketFactory(factory, trust).build();
        try (Response response = client.newCall(new Request.Builder().url(url).build())
                .execute()) {
            return "platform=" + Platform.get().getClass().getSimpleName() + " protocol="
                    + response.protocol() + " body=" + response.body().string();
        }
    }
}
