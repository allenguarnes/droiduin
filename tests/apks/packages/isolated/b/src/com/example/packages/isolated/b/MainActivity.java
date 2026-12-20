package com.example.packages.isolated.b;

import android.app.Activity;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.os.Bundle;
import android.util.Log;
import com.example.packages.isolated.App;
import com.example.packages.isolated.a.A;
import dalvik.system.PathClassLoader;
import java.util.Arrays;

/**
 * Split b's launcher activity (tests/framework/packages.sh): logs its class loader chain (b's,
 * then a's, which b uses, then the base's), its split contexts, what each loader sees, and a
 * PathClassLoader of its own over its split's APK, as Chromium makes one when a split
 * context's loader looks wrong.
 */
public class MainActivity extends Activity {
    private static final String TAG = App.TAG;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        try {
            ClassLoader own = getClass().getClassLoader();
            ClassLoader base = App.class.getClassLoader();
            Context a = createContextForSplit("a");
            Context b = createContextForSplit("b");
            Log.d(TAG, "loaders b=" + (b.getClassLoader() == own)
                    + " a=" + (a.getClassLoader() == own.getParent())
                    + " base=" + (a.getClassLoader().getParent() == base)
                    + " context=" + (getClassLoader() == own)
                    + " app=" + (getApplicationContext().getClassLoader() == a.getClassLoader())
                    + " cached=" + (createContextForSplit("b").getClassLoader() == own)
                    + " path=" + (own instanceof PathClassLoader)
                    + " null=" + (createContextForSplit(null).getClassLoader() == base));
            Log.d(TAG, "classes " + A.hello() + " base sees a=" + sees(base, A.class)
                    + " a sees b=" + sees(a.getClassLoader(), getClass()));
            try {
                createContextForSplit("missing");
            } catch (Exception e) {
                Log.d(TAG, "missing split " + e.getClass().getSimpleName());
            }
            ApplicationInfo ai = getApplicationInfo();
            String apk = ai.splitSourceDirs[Arrays.binarySearch(ai.splitNames, "b")];
            Class<?> again = new PathClassLoader(apk, a.getClassLoader())
                    .loadClass(getClass().getName());
            Log.d(TAG, "own loader over split b: loaded=" + (again.getName().equals(getClass()
                    .getName())) + " distinct=" + (again != getClass()) + " isolated="
                    + ((ApplicationInfo.class.getField("privateFlags").getInt(ai)
                            & (1 << 15)) != 0));
        } catch (Throwable e) {
            Log.e(TAG, "failed", e);
        }
        finish();
    }

    private static boolean sees(ClassLoader loader, Class<?> c) {
        try {
            return Class.forName(c.getName(), false, loader) == c;
        } catch (ClassNotFoundException e) {
            return false;
        }
    }
}
