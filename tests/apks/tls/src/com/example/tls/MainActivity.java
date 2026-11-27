package com.example.tls;

import android.app.Activity;
import android.os.Bundle;
import android.util.Base64;
import android.util.Log;
import dalvik.system.DexClassLoader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Runs {@link Probe} against the server the {@code host}, {@code port} and {@code cert}
 * (base64 DER) extras name, off the main thread, and logs each stack's line under the tag
 * "Tls", then "done". OkHttp versions come from the APK's assets, each a dex jar loaded over
 * its dependencies' loader (okio 1 for OkHttp 2 and 3; okio 3 and the Kotlin standard
 * library for 4 and 5), in the order {@code build.sh} lists them in {@code okhttp.txt}.
 */
public class MainActivity extends Activity {
    static final String TAG = "Tls";

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        final String host = getIntent().getStringExtra("host");
        final int port = Integer.parseInt(getIntent().getStringExtra("port"));
        final byte[] cert = Base64.decode(getIntent().getStringExtra("cert"), Base64.DEFAULT);
        new Thread(() -> {
            try {
                new Probe(host, port, cert, line -> Log.d(TAG, line)).run(okhttp());
            } catch (Exception e) {
                Log.e(TAG, "probe failed", e);
            }
            Log.d(TAG, "done");
            runOnUiThread(this::finish);
        }, "probe").start();
    }

    /** OkHttp name to its loader, from assets/okhttp.txt ("name deps-jar okhttp-jar"). */
    private Map<String, ClassLoader> okhttp() throws Exception {
        Map<String, ClassLoader> loaders = new LinkedHashMap<>();
        Map<String, ClassLoader> deps = new LinkedHashMap<>();
        String list;
        try (InputStream in = getAssets().open("okhttp.txt")) {
            list = new String(read(in), "UTF-8");
        }
        for (String line : list.split("\n")) {
            String[] f = line.trim().split(" ");
            if (f.length != 3) {
                continue;
            }
            ClassLoader dep = deps.get(f[1]);
            if (dep == null) {
                dep = load(f[1], getClassLoader());
                deps.put(f[1], dep);
            }
            loaders.put(f[0], load(f[2], dep));
        }
        return loaders;
    }

    private ClassLoader load(String asset, ClassLoader parent) throws Exception {
        File file = new File(getCodeCacheDir(), asset);
        try (InputStream in = getAssets().open(asset);
                OutputStream out = new FileOutputStream(file)) {
            out.write(read(in));
        }
        file.setReadOnly();
        return new DexClassLoader(file.getPath(), getCodeCacheDir().getPath(), null, parent);
    }

    private static byte[] read(InputStream in) throws Exception {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[65536];
        for (int n; (n = in.read(buf)) > 0; ) {
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }
}
