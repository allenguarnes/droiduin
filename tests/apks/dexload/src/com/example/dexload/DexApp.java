package com.example.dexload;

import android.app.Application;
import android.content.Context;
import dalvik.system.DexClassLoader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;

/** Loads entry.dex (the launcher activity) from assets before any activity is created. */
public class DexApp extends Application {
    static ClassLoader entry;

    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(base);
        Factory.calls.add("attach");
        try {
            File f = new File(base.getCodeCacheDir(), "entry.dex");
            f.delete(); // read-only from the last run
            try (InputStream in = base.getAssets().open("entry.dex");
                    OutputStream out = new FileOutputStream(f)) {
                byte[] buf = new byte[8192];
                for (int n; (n = in.read(buf)) > 0; ) {
                    out.write(buf, 0, n);
                }
            }
            // Read-only, as Android 14 wants dex loaded at runtime.
            f.setReadOnly();
            entry = new DexClassLoader(f.getPath(), null, null, base.getClassLoader());
        } catch (java.io.IOException e) {
            throw new RuntimeException(e);
        }
    }
}
