package droiduin.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.util.Log;
import android.widget.Toast;

/**
 * Android's uninstall confirmation (PackageInstaller's UninstallerActivity and
 * UninstallAlertDialogFragment) for {@code ACTION_DELETE} and {@code ACTION_UNINSTALL_PACKAGE}
 * with a {@code package:} URI, shown in the app's window as a DeviceDefault alert dialog in
 * the system's night mode: the app's label as title, "Do you want to uninstall this app?",
 * Cancel and OK. OK uninstalls through {@link InstalledPackages#uninstall} (which broadcasts
 * {@code PACKAGE_REMOVED}).
 *
 * <p>Results, as Android: a caller targeting API 28+ without {@code REQUEST_DELETE_PACKAGES}
 * gets {@code RESULT_FIRST_USER} and no dialog; an unknown package shows "App not found",
 * then {@code RESULT_CANCELED}; Cancel gives {@code RESULT_CANCELED}. After OK, with
 * {@code EXTRA_RETURN_RESULT} the caller gets {@code RESULT_OK} or {@code RESULT_FIRST_USER}
 * with {@code EXTRA_INSTALL_RESULT} (PackageManager's legacy delete code); without it, a
 * failure shows a toast. Droiduin lets an app uninstall only packages it installed (the host
 * checks it), so for others, the app itself included, it says so instead of asking and
 * answers {@code RESULT_FIRST_USER}.
 *
 * <p>The dialog stands in for UninstallerActivity, a dialog activity over the caller
 * ({@link ActivityTask#startOutside}): the caller pauses while it is up and gets its result
 * before {@code onResume}.
 */
final class Uninstaller {
    private static final String TAG = "Uninstaller";
    /** PackageManager's hidden legacy delete codes, which {@code EXTRA_INSTALL_RESULT} holds. */
    private static final int DELETE_SUCCEEDED = 1;
    private static final int DELETE_FAILED_INTERNAL_ERROR = -1;
    /** Intent's hidden {@code EXTRA_INSTALL_RESULT}. */
    private static final String EXTRA_INSTALL_RESULT = "android.intent.extra.INSTALL_RESULT";

    private Uninstaller() {}

    /** Whether {@code intent} asks to uninstall a package. */
    static boolean handles(Intent intent) {
        String action = intent.getAction();
        return intent.getComponent() == null && intent.getData() != null
                && "package".equals(intent.getData().getScheme())
                && (Intent.ACTION_DELETE.equals(action)
                        || Intent.ACTION_UNINSTALL_PACKAGE.equals(action));
    }

    /**
     * Asks the user in {@code host}'s window to uninstall {@code intent}'s package;
     * {@code caller} gets the result for {@code requestCode}.
     */
    static void start(Intent intent, Activity host, Activity caller, int requestCode) {
        int targetSdk = host.getApplicationInfo().targetSdkVersion;
        if (targetSdk >= android.os.Build.VERSION_CODES.P
                && Permissions.check(android.Manifest.permission.REQUEST_DELETE_PACKAGES,
                        targetSdk) != PackageManager.PERMISSION_GRANTED) {
            Log.w(TAG, host.getPackageName() + " does not request "
                    + android.Manifest.permission.REQUEST_DELETE_PACKAGES);
            ActivityTask.postResult(caller, requestCode, Activity.RESULT_FIRST_USER, null);
            return;
        }
        String packageName = intent.getData().getEncodedSchemeSpecificPart();
        boolean returnResult = intent.getBooleanExtra(Intent.EXTRA_RETURN_RESULT, false);
        ActivityTask.Outside dialog = ActivityTask.startOutside(caller, requestCode, false);
        host.runOnUiThread(() -> ask(host, packageName, returnResult, dialog));
    }

    private static void ask(Activity host, String packageName, boolean returnResult,
            ActivityTask.Outside dialog) {
        PackageManager pm = host.getPackageManager();
        boolean night = (host.getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        // PackageInstaller's Theme.AlertDialogActivity, and its values-night.
        AlertDialog.Builder b = new AlertDialog.Builder(host, night
                ? android.R.style.Theme_DeviceDefault_Dialog_Alert
                : android.R.style.Theme_DeviceDefault_Light_Dialog_Alert);
        ApplicationInfo app;
        try {
            app = pm.getApplicationInfo(packageName, 0);
        } catch (PackageManager.NameNotFoundException e) {
            Log.w(TAG, "Not uninstalling " + packageName + ": not found");
            b.setTitle("App not found")
                    .setMessage("The app wasn’t found in the list of installed apps.")
                    .setPositiveButton(android.R.string.ok, null)
                    .setOnDismissListener(d -> dialog.finish(Activity.RESULT_CANCELED, null))
                    .show();
            return;
        }
        CharSequence label = app.loadLabel(pm);
        String me = host.getPackageName();
        if (!me.equals(InstalledPackages.installer(packageName))) {
            Log.w(TAG, "Not uninstalling " + packageName + ": " + me + " did not install it");
            b.setTitle("Not allowed")
                    .setMessage(host.getApplicationInfo().loadLabel(pm)
                            + " can uninstall only the apps it installed. To uninstall "
                            + label + ", use Droiduin Hub.")
                    .setPositiveButton(android.R.string.ok, null)
                    .setOnDismissListener(d -> dialog.finish(Activity.RESULT_FIRST_USER, null))
                    .show();
            return;
        }
        boolean[] confirmed = new boolean[1];
        b.setTitle(label)
                .setMessage("Do you want to uninstall this app?")
                .setPositiveButton(android.R.string.ok, (d, which) -> {
                    confirmed[0] = true;
                    Log.i(TAG, "Uninstall " + packageName + ": confirmed");
                    uninstall(host, packageName, label, me, returnResult, dialog);
                })
                .setNegativeButton(android.R.string.cancel, null)
                .setOnDismissListener(d -> {
                    if (!confirmed[0]) {
                        Log.i(TAG, "Uninstall " + packageName + ": cancelled");
                        dialog.finish(Activity.RESULT_CANCELED, null);
                    }
                })
                .show();
        if (Log.DIAGNOSTICS) {
            Log.i(TAG, "Asking to uninstall " + packageName);
        }
    }

    private static void uninstall(Activity host, String packageName, CharSequence label,
            String me, boolean returnResult, ActivityTask.Outside dialog) {
        Thread t = new Thread(() -> {
            String error = InstalledPackages.uninstall(packageName, me);
            if (error != null) {
                Log.w(TAG, "Uninstalling " + packageName + " failed: " + error);
            }
            if (returnResult) {
                dialog.finish(error == null ? Activity.RESULT_OK : Activity.RESULT_FIRST_USER,
                        new Intent().putExtra(EXTRA_INSTALL_RESULT,
                                error == null ? DELETE_SUCCEEDED : DELETE_FAILED_INTERNAL_ERROR));
                return;
            }
            // UninstallUninstalling sets no result then.
            dialog.finish(Activity.RESULT_CANCELED, null);
            if (error != null) {
                host.runOnUiThread(() -> Toast.makeText(host, "Uninstalling " + label
                        + " unsuccessful.", Toast.LENGTH_LONG).show());
            }
        }, "Uninstaller");
        t.setDaemon(true);
        t.start();
    }
}
