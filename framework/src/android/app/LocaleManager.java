package android.app;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.LocaleList;
import android.os.Process;

import droiduin.settings.SystemSettings;

/**
 * The {@code locale} service: Android 13's per-app languages. An app's own languages are kept
 * per app in the prefix's {@code permissions.toml} (by the natives, {@code crates/settings}),
 * where the hub edits them too; the configuration puts them ahead of the system's (the
 * desktop's) languages, as AOSP's {@code LocaleOverlayHelper} does. Setting them applies them
 * as AOSP does: the {@code ACTION_LOCALE_CHANGED} broadcast to the app, and a configuration
 * change that recreates its activities (unless they handle {@code locale}).
 *
 * <p>Another package's languages: as AOSP's {@code LocaleManagerService}, an app may read them
 * only for packages it installed; reading others needs {@code READ_APP_SPECIFIC_LOCALES} and
 * setting them {@code CHANGE_CONFIGURATION}, signature permissions no app here holds.
 */
public class LocaleManager {
    private static final String TAG = "LocaleManager";
    private final Context mContext;

    LocaleManager(Context context) {
        mContext = context;
    }

    /** The {@code locale} service of {@code context}. */
    @droiduin.Internal
    public static LocaleManager create(Context context) {
        return new LocaleManager(context);
    }

    /** Sets the app's own languages; an empty list goes back to the system's. */
    public void setApplicationLocales(android.os.LocaleList p0) {
        setApplicationLocales(mContext.getPackageName(), p0);
    }

    /**
     * AOSP's system API: sets {@code p0}'s languages. Only the app's own package; others need
     * {@code CHANGE_CONFIGURATION}.
     */
    @droiduin.Internal
    public void setApplicationLocales(String p0, android.os.LocaleList p1) {
        java.util.Objects.requireNonNull(p0);
        java.util.Objects.requireNonNull(p1);
        if (!isOwn(p0)) {
            known(p0);
            throw denied("setApplicationLocales",
                    android.Manifest.permission.CHANGE_CONFIGURATION);
        }
        if (getApplicationLocales().equals(p1)) {
            return;
        }
        if (!SystemSettings.setAppLocales(p1)) {
            android.util.Log.w(TAG, "Could not store the languages of " + p0);
            return;
        }
        Intent intent = new Intent(Intent.ACTION_LOCALE_CHANGED)
                .putExtra(Intent.EXTRA_PACKAGE_NAME, p0)
                .putExtra(Intent.EXTRA_LOCALE_LIST, p1)
                .setPackage(p0)
                .addFlags(Intent.FLAG_RECEIVER_FOREGROUND);
        mContext.sendBroadcast(intent);
    }

    /**
     * The app's own languages, as stored (a change applies to the configuration a moment
     * later); empty when it follows the system's.
     */
    public android.os.LocaleList getApplicationLocales() {
        return SystemSettings.appLocalesOf(mContext.getPackageName());
    }

    /**
     * {@code p0}'s own languages: the app's, or a package it installed; for others the caller
     * would need {@code READ_APP_SPECIFIC_LOCALES}.
     */
    public android.os.LocaleList getApplicationLocales(String p0) {
        java.util.Objects.requireNonNull(p0);
        if (isOwn(p0)) {
            return getApplicationLocales();
        }
        known(p0);
        String installer;
        try {
            installer = mContext.getPackageManager().getInstallerPackageName(p0);
        } catch (IllegalArgumentException e) {
            installer = null;
        }
        if (!mContext.getPackageName().equals(installer)) {
            throw denied("getApplicationLocales",
                    "android.permission.READ_APP_SPECIFIC_LOCALES");
        }
        return SystemSettings.appLocalesOf(p0);
    }

    /** The desktop's languages, without the app's own. */
    public android.os.LocaleList getSystemLocales() {
        return SystemSettings.systemLocales();
    }

    /**
     * Sets the languages the app says it supports, in place of its manifest's
     * {@code localeConfig} (the hub offers them); null removes the override.
     */
    public void setOverrideLocaleConfig(android.app.LocaleConfig p0) {
        LocaleList locales = p0 == null ? null : p0.getSupportedLocales();
        if (p0 != null && locales == null) {
            locales = LocaleList.getEmptyLocaleList();
        }
        if (!SystemSettings.setLocaleConfig(locales)) {
            android.util.Log.w(TAG, "Could not store the supported languages");
        }
    }

    /** The override the app set with {@link #setOverrideLocaleConfig}, else null. */
    public android.app.LocaleConfig getOverrideLocaleConfig() {
        LocaleList locales = SystemSettings.localeConfig();
        return locales == null ? null : new LocaleConfig(locales);
    }

    private boolean isOwn(String packageName) {
        return mContext.getPackageName().equals(packageName);
    }

    /** As AOSP: an unknown package is an IllegalArgumentException, before any permission. */
    private void known(String packageName) {
        try {
            mContext.getPackageManager().getPackageInfo(packageName, 0);
        } catch (PackageManager.NameNotFoundException e) {
            throw new IllegalArgumentException("Unknown package: " + packageName
                    + " for user " + android.os.UserHandle.myUserId());
        }
    }

    /** {@code enforceCallingOrSelfPermission}'s exception for a permission no app holds. */
    private static SecurityException denied(String what, String permission) {
        return new SecurityException(what + ": Neither user " + Process.myUid()
                + " nor current process has " + permission + ".");
    }
}
