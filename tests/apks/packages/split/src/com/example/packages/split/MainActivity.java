package com.example.packages.split;

import android.app.Activity;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.os.Bundle;
import android.util.Log;
import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * An app delivered as split APKs (tests/framework/packages.sh): reads a string that only its
 * xxhdpi config split has, sees its German config split's locale, runs its feature split's
 * code, and logs its splits as the package manager reports them. It runs as its feature
 * split's launcher activity (a subclass), which it logs with that activity's split.
 */
public class MainActivity extends Activity {
    public static final String TAG = "Split";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        try {
            Log.d(TAG, "density " + getString(R.string.density) + " de="
                    + Arrays.asList(getAssets().getLocales()).contains("de"));
            Object feature = Class.forName("com.example.packages.split.feature.Feature")
                    .getMethod("hello").invoke(null);
            Log.d(TAG, "feature " + feature);
            ApplicationInfo ai = getApplicationInfo();
            List<String> dirs = new ArrayList<>();
            for (String d : ai.splitSourceDirs != null ? ai.splitSourceDirs : new String[0]) {
                dirs.add(new File(d).getName());
            }
            PackageInfo p = getPackageManager().getPackageInfo(getPackageName(), 0);
            Log.d(TAG, "splits " + Arrays.toString(ai.splitNames) + " " + dirs
                    + " public=" + Arrays.equals(ai.splitSourceDirs, ai.splitPublicSourceDirs)
                    + " info=" + Arrays.toString(p.splitNames) + " revisions="
                    + (p.splitRevisionCodes != null ? p.splitRevisionCodes.length : -1));
            Log.d(TAG, "base manifest label=" + getPackageManager().getApplicationLabel(ai)
                    + " version=" + p.versionCode);
            Log.d(TAG, "activity " + getComponentName().getShortClassName() + " split="
                    + getPackageManager().getActivityInfo(getComponentName(), 0).splitName);
        } catch (Throwable e) {
            Log.e(TAG, "failed", e);
        }
        finish();
    }
}
