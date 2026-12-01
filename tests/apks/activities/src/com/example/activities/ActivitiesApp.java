package com.example.activities;

import android.app.Activity;
import android.app.Application;
import android.os.Bundle;
import android.util.Log;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.util.ServiceLoader;

/**
 * Reads Java resources from the APK, and counts started Activities through
 * ActivityLifecycleCallbacks as AndroidX's ProcessLifecycleOwner does: the count must not
 * drop to zero while one Activity starts another.
 */
public class ActivitiesApp extends Application {
    static final String TAG = "Acts";
    private int mStarted;

    @Override
    public void onCreate() {
        super.onCreate();
        // The manifest's URL names the APK ("jar:file:/.../base.apk!/AndroidManifest.xml").
        String manifest = String.valueOf(getClassLoader().getResource("AndroidManifest.xml"));
        manifest = manifest.substring(manifest.lastIndexOf('/', manifest.indexOf('!')) + 1);
        Log.d(TAG, "resources sql=" + read("/migrations/01.sql")
                + " service=" + service()
                + " manifest=" + manifest
                + " dex=" + getClassLoader().getResource("classes.dex"));
        registerActivityLifecycleCallbacks(new Callbacks() {
            @Override
            public void onActivityStarted(Activity activity) {
                if (mStarted++ == 0) {
                    Log.d(TAG, "process started");
                }
            }

            @Override
            public void onActivityStopped(Activity activity) {
                if (--mStarted == 0) {
                    Log.d(TAG, "process stopped");
                }
            }
        });
    }

    private String read(String name) {
        try (InputStream in = getClass().getResourceAsStream(name)) {
            if (in == null) {
                return null;
            }
            return new BufferedReader(new InputStreamReader(in, "UTF-8")).readLine();
        } catch (java.io.IOException e) {
            return e.toString();
        }
    }

    private String service() {
        StringBuilder b = new StringBuilder();
        for (Greeter g : ServiceLoader.load(Greeter.class, getClassLoader())) {
            b.append(g.greet());
        }
        return b.toString();
    }

    /** The callbacks the test does not use. */
    abstract static class Callbacks implements ActivityLifecycleCallbacks {
        @Override
        public void onActivityCreated(Activity activity, Bundle state) {
        }

        @Override
        public void onActivityResumed(Activity activity) {
        }

        @Override
        public void onActivityPaused(Activity activity) {
        }

        @Override
        public void onActivitySaveInstanceState(Activity activity, Bundle state) {
        }

        @Override
        public void onActivityDestroyed(Activity activity) {
        }
    }
}
