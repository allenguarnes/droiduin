package com.example.netpolicy;

import android.app.Activity;
import android.os.Bundle;
import android.security.NetworkSecurityPolicy;
import android.util.Log;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * Logs (tag "Net") the app's NetworkSecurityPolicy answers, then one line per request through
 * HttpURLConnection, over plain http: to the {@code http} port and over https: (the default
 * SSLContext, so the network security config's trust anchors and pins) to the {@code https}
 * port, each to 127.0.0.1 and to localhost, then "done".
 */
public class MainActivity extends Activity {
    private static final String TAG = "Net";

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        final String http = getIntent().getStringExtra("http");
        final String https = getIntent().getStringExtra("https");
        new Thread(() -> {
            NetworkSecurityPolicy policy = NetworkSecurityPolicy.getInstance();
            Log.d(TAG, "policy all=" + policy.isCleartextTrafficPermitted() + " localhost="
                    + policy.isCleartextTrafficPermitted("localhost") + " 127.0.0.1="
                    + policy.isCleartextTrafficPermitted("127.0.0.1"));
            for (String host : new String[] {"127.0.0.1", "localhost"}) {
                Log.d(TAG, "http " + host + " " + get("http://" + host + ":" + http + "/"));
                Log.d(TAG, "https " + host + " " + get("https://" + host + ":" + https + "/"));
            }
            Log.d(TAG, "done");
            runOnUiThread(this::finish);
        }, "probe").start();
    }

    /** "code=<status> body=<first line of the body>", or "failed <exception>". */
    private static String get(String url) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            int code = c.getResponseCode();
            ByteArrayOutputStream body = new ByteArrayOutputStream();
            try (InputStream in = c.getInputStream()) {
                byte[] buf = new byte[256];
                for (int n; (n = in.read(buf)) > 0; ) {
                    body.write(buf, 0, n);
                }
            }
            String text = body.toString("UTF-8").trim();
            int end = text.indexOf('\n');
            return "code=" + code + " body=" + (end < 0 ? text : text.substring(0, end));
        } catch (Exception e) {
            return "failed " + e;
        } finally {
            if (c != null) {
                c.disconnect();
            }
        }
    }
}
