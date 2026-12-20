package com.example.packages.isolated;

import android.app.Application;
import android.content.Context;
import android.util.Log;
import java.lang.reflect.Field;

/**
 * The base's application. As Chromium's SplitChromeApplication does, it gives its base context
 * split a's class loader (reflection on ContextImpl.mClassLoader), so the application
 * context's loader sees that split's classes.
 */
public class App extends Application {
    public static final String TAG = "Isolated";

    @Override
    public void onCreate() {
        super.onCreate();
        try {
            ClassLoader a = createContextForSplit("a").getClassLoader();
            Context base = getBaseContext();
            Field f = base.getClass().getDeclaredField("mClassLoader");
            f.setAccessible(true);
            f.set(base, a);
            Log.d(TAG, "app loader replaced=" + (getClassLoader() == a));
        } catch (Throwable e) {
            Log.e(TAG, "replacing the loader failed", e);
        }
    }
}
