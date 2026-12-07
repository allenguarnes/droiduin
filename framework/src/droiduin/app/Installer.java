package droiduin.app;

import android.app.Activity;
import android.app.Application;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.util.Log;
import android.widget.Toast;

/**
 * Android's package installer (PackageInstaller's InstallStart, InstallStaging,
 * PackageInstallerActivity, InstallInstalling and InstallSuccess/InstallFailed) for
 * {@code ACTION_VIEW} of an APK ({@code application/vnd.android.package-archive}) and
 * {@code ACTION_INSTALL_PACKAGE}, with a {@code content:} URI, as Android 15's InstallStart
 * takes them: what apps start to install a downloaded APK, an update of
 * themselves among them. The package manager reports it as AOSP's
 * {@code com.android.packageinstaller/.InstallStart} ({@link HostIntents#resolve}).
 *
 * <p>A {@code file:} URI resolves to nothing, as there: an app targeting API 24+ gets
 * {@link android.os.FileUriExposedException} from {@code startActivity} (Android's default
 * {@code StrictMode} policy for those apps, {@link #checkFileUri}), an older one
 * {@code ActivityNotFoundException}. {@code package:} (installing an existing package for
 * another user) has no meaning with one user and resolves to nothing either.
 *
 * <p>As InstallStart: a caller targeting API 26+ that does not request
 * {@code REQUEST_INSTALL_PACKAGES} gets {@code RESULT_CANCELED}. Without the "install unknown
 * apps" access ({@link PackageManager#canRequestPackageInstalls}) the app's page in the hub
 * opens, where the user turns its "Install other apps" switch on (Android's "unknown sources"
 * dialog leads to the same setting), and the install waits up to ten minutes for it. The
 * APK is read through the app's own access to the URI (its FileProvider, or a URI granted to
 * it) into its {@code code_cache/package_installer/}, then installed as a
 * {@link android.content.pm.PackageInstaller} session's is ({@link InstalledPackages#install},
 * which the host checks: the same signer as an installed version, no downgrade), except that
 * the user always confirms it, outside the app (Droiduin's dialog: the package's label and
 * icon, "update" when it replaces an installed version), as PackageInstallerActivity always
 * asks. A self-update ends the app once in place (`crate::install`): it starts on the new
 * version when next opened.
 *
 * <p>Results, as Android: Cancel gives {@code RESULT_CANCELED}; with
 * {@code EXTRA_RETURN_RESULT} the caller gets {@code RESULT_OK} or {@code RESULT_FIRST_USER}
 * with {@code EXTRA_INSTALL_RESULT} (PackageManager's legacy install code); without it,
 * {@code RESULT_CANCELED}, and a failure shows a toast (InstallFailed's message). Success
 * broadcasts {@code PACKAGE_ADDED} (and {@code PACKAGE_REPLACED}) to the app. The installer
 * stands in for a dialog activity over the caller ({@link ActivityTask#startOutside}).
 */
final class Installer {
    private static final String TAG = "Installer";
    static final String APK_TYPE = "application/vnd.android.package-archive";
    /** What {@link HostIntents#resolve} reports for these intents. */
    static final android.content.ComponentName COMPONENT = new android.content.ComponentName(
            "com.android.packageinstaller", "com.android.packageinstaller.InstallStart");
    /** Intent's hidden {@code EXTRA_INSTALL_RESULT}. */
    private static final String EXTRA_INSTALL_RESULT = "android.intent.extra.INSTALL_RESULT";
    /** PackageManager's hidden legacy install codes. */
    private static final int INSTALL_SUCCEEDED = 1;
    private static final int INSTALL_FAILED_INVALID_APK = -2;
    private static final int INSTALL_FAILED_UPDATE_INCOMPATIBLE = -7;
    private static final int INSTALL_FAILED_VERSION_DOWNGRADE = -25;
    private static final int INSTALL_FAILED_INTERNAL_ERROR = -110;
    private static final int INSTALL_FAILED_NO_MATCHING_ABIS = -113;
    /** How long the install waits for the user to allow installs, and how often it looks. */
    private static final long USER_ACTION_TIMEOUT_MS = 10 * 60 * 1000;
    private static final long USER_ACTION_POLL_MS = 500;
    private static final java.util.concurrent.atomic.AtomicInteger NEXT =
            new java.util.concurrent.atomic.AtomicInteger();

    private Installer() {}

    /** Whether {@code intent} asks to install an APK. */
    static boolean handles(Intent intent) {
        Uri data = intent.getData();
        String scheme = data != null ? data.getScheme() : null;
        if (intent.getComponent() != null
                || !"content".equals(scheme)) {
            return false;
        }
        String action = intent.getAction();
        return Intent.ACTION_INSTALL_PACKAGE.equals(action)
                || Intent.ACTION_VIEW.equals(action) && APK_TYPE.equals(intent.getType());
    }

    /**
     * Throws what Android's {@code Intent.prepareToLeaveProcess} throws for an install intent
     * with a {@code file:} URI from an app targeting API 24+ (outside {@code /system/}).
     */
    static void checkFileUri(Intent intent) {
        Uri data = intent.getData();
        String action = intent.getAction();
        if (intent.getComponent() != null || data == null || !"file".equals(data.getScheme())
                || !Intent.ACTION_INSTALL_PACKAGE.equals(action)
                        && !(Intent.ACTION_VIEW.equals(action)
                                && APK_TYPE.equals(intent.getType()))
                || data.getPath() != null && data.getPath().startsWith("/system/")) {
            return;
        }
        Application app = android.app.ActivityThread.currentApplication();
        if (app != null && app.getApplicationInfo().targetSdkVersion
                >= android.os.Build.VERSION_CODES.N) {
            throw new android.os.FileUriExposedException(
                    data + " exposed beyond app through Intent.getData()");
        }
    }

    /** Installs {@code intent}'s APK; {@code caller} gets the result for {@code requestCode}. */
    static void start(Intent intent, Activity caller, int requestCode) {
        Application app = android.app.ActivityThread.currentApplication();
        int targetSdk = app.getApplicationInfo().targetSdkVersion;
        if (targetSdk >= android.os.Build.VERSION_CODES.O && !requestsInstall(app)) {
            Log.e(TAG, app.getPackageName() + " needs to declare permission "
                    + android.Manifest.permission.REQUEST_INSTALL_PACKAGES);
            ActivityTask.postResult(caller, requestCode, Activity.RESULT_CANCELED, null);
            return;
        }
        boolean returnResult = intent.getBooleanExtra(Intent.EXTRA_RETURN_RESULT, false);
        ActivityTask.Outside outside = ActivityTask.startOutside(caller, requestCode, false);
        Thread t = new Thread(() -> {
            int code = install(app, intent.getData());
            if (code == 0) {
                Log.i(TAG, "Install of " + intent.getData() + ": cancelled");
                outside.finish(Activity.RESULT_CANCELED, null);
            } else if (returnResult) {
                outside.finish(code == INSTALL_SUCCEEDED ? Activity.RESULT_OK
                        : Activity.RESULT_FIRST_USER,
                        new Intent().putExtra(EXTRA_INSTALL_RESULT, code));
            } else {
                outside.finish(Activity.RESULT_CANCELED, null);
                if (code != INSTALL_SUCCEEDED) {
                    toast(app, message(code));
                }
            }
        }, "Installer");
        t.setDaemon(true);
        t.start();
    }

    private static boolean requestsInstall(Application app) {
        try {
            String[] requested = app.getPackageManager().getPackageInfo(app.getPackageName(),
                    PackageManager.GET_PERMISSIONS).requestedPermissions;
            return requested != null && java.util.Arrays.asList(requested)
                    .contains(android.Manifest.permission.REQUEST_INSTALL_PACKAGES);
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    /** Installs {@code uri}'s APK: a legacy install code, or 0 when the user cancelled. */
    private static int install(Application app, Uri uri) {
        PackageManager pm = app.getPackageManager();
        String me = app.getPackageName();
        if (!pm.canRequestPackageInstalls()) {
            Log.i(TAG, "Waiting for the user to allow " + me + " to install apps");
            HostIntents.openAppInfo(me);
            long deadline = System.currentTimeMillis() + USER_ACTION_TIMEOUT_MS;
            while (!pm.canRequestPackageInstalls()) {
                if (System.currentTimeMillis() > deadline) {
                    return 0;
                }
                try {
                    Thread.sleep(USER_ACTION_POLL_MS);
                } catch (InterruptedException e) {
                    return 0;
                }
            }
        }
        java.io.File dir = new java.io.File(app.getCodeCacheDir(),
                "package_installer/intent-" + android.os.Process.myPid() + "-"
                        + NEXT.incrementAndGet());
        java.io.File apk = new java.io.File(dir, "base.apk");
        try {
            if (!dir.mkdirs()) {
                throw new java.io.IOException("Cannot create " + dir);
            }
            try (java.io.InputStream in = app.getContentResolver().openInputStream(uri);
                    java.io.OutputStream out = new java.io.FileOutputStream(apk)) {
                if (in == null) {
                    throw new java.io.IOException("Nothing to read at " + uri);
                }
                in.transferTo(out);
            }
            PackageInfo info = pm.getPackageArchiveInfo(apk.getPath(), 0);
            if (info == null) {
                Log.w(TAG, uri + " is not a readable APK");
                return INSTALL_FAILED_INVALID_APK;
            }
            boolean replacing = installed(pm, info.packageName);
            String error = InstalledPackages.install(new String[] {apk.getPath()}, me, true);
            if (error == null) {
                Log.i(TAG, "Installed " + info.packageName);
                broadcast(Intent.ACTION_PACKAGE_ADDED, info.packageName, replacing);
                if (replacing) {
                    broadcast(Intent.ACTION_PACKAGE_REPLACED, info.packageName, true);
                }
                return INSTALL_SUCCEEDED;
            }
            Log.w(TAG, "Installing " + info.packageName + " failed: " + error);
            return error.contains("the user cancelled") ? 0
                    : error.contains("update incompatible")
                            || error.contains("it can't be replaced")
                            ? INSTALL_FAILED_UPDATE_INCOMPATIBLE
                    : error.contains("(downgrade)") ? INSTALL_FAILED_VERSION_DOWNGRADE
                    : error.contains("this device's ABI)") ? INSTALL_FAILED_NO_MATCHING_ABIS
                    : INSTALL_FAILED_INTERNAL_ERROR;
        } catch (java.io.IOException | SecurityException e) {
            Log.w(TAG, "Cannot read " + uri + ": " + e);
            return INSTALL_FAILED_INVALID_APK;
        } finally {
            apk.delete();
            dir.delete();
        }
    }

    private static boolean installed(PackageManager pm, String packageName) {
        try {
            pm.getPackageInfo(packageName, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    /** A package broadcast to the app, as the system sends it. */
    private static void broadcast(String action, String packageName, boolean replacing) {
        Intent intent = new Intent(action, Uri.fromParts("package", packageName, null))
                .putExtra(Intent.EXTRA_UID, android.os.Process.myUid());
        if (replacing) {
            intent.putExtra(Intent.EXTRA_REPLACING, true);
        }
        Broadcasts.send(intent);
    }

    /** InstallFailed's message for {@code code}. */
    private static String message(int code) {
        return switch (code) {
            case INSTALL_FAILED_INVALID_APK -> "App not installed as package appears to be invalid.";
            case INSTALL_FAILED_UPDATE_INCOMPATIBLE, INSTALL_FAILED_VERSION_DOWNGRADE ->
                    "App not installed as package conflicts with an existing package.";
            case INSTALL_FAILED_NO_MATCHING_ABIS ->
                    "App not installed as app isn’t compatible with your phone.";
            default -> "App not installed.";
        };
    }

    private static void toast(Application app, String text) {
        new android.os.Handler(android.os.Looper.getMainLooper())
                .post(() -> Toast.makeText(app, text, Toast.LENGTH_LONG).show());
    }
}
