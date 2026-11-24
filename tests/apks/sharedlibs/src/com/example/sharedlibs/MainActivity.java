package com.example.sharedlibs;

import android.app.Activity;
import android.os.Bundle;
import android.util.Log;

import java.io.File;
import java.util.Arrays;

/**
 * Logs what the shared library setup gives this app (system libraries, its
 * ApplicationInfo.sharedLibraryFiles, whether org.apache.http.legacy loads), then, when it
 * loads, a POST through DefaultHttpClient to a local server (see {@link Http}), and finishes.
 */
public class MainActivity extends Activity {
    static final String TAG = "SharedLibs";

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        String[] files = getApplicationInfo().sharedLibraryFiles;
        String names = "null";
        if (files != null) {
            String[] n = new String[files.length];
            for (int i = 0; i < files.length; i++) {
                n[i] = new File(files[i]).getName();
            }
            names = Arrays.toString(n);
        }
        StringBuilder libs = new StringBuilder();
        for (android.content.pm.SharedLibraryInfo l : getPackageManager().getSharedLibraries(0)) {
            libs.append(l.getName()).append(':').append(l.getType()).append(':')
                    .append(l.getDeclaringPackage().getPackageName());
        }
        Log.d(TAG, "system=" + Arrays.toString(getPackageManager().getSystemSharedLibraryNames())
                + " libs=" + libs + " files=" + names);
        try {
            Log.d(TAG, Http.getChunked());
        } catch (Exception e) {
            Log.e(TAG, "get failed", e);
        }
        boolean loads;
        try {
            Class.forName("org.apache.http.entity.InputStreamEntity");
            loads = true;
        } catch (ClassNotFoundException e) {
            loads = false;
            Log.d(TAG, "InputStreamEntity ClassNotFoundException");
        }
        if (loads) {
            try {
                Log.d(TAG, Http.post("hello"));
            } catch (Exception e) {
                Log.e(TAG, "http failed", e);
            }
        }
        finish();
    }
}
