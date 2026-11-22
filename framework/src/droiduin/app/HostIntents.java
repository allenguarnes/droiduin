package droiduin.app;

import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.util.Log;

/**
 * Activity intents for other apps or the system that the host desktop answers, since no
 * other Android app runs here:
 * <ul>
 * <li>{@code ACTION_VIEW} of an {@code http}, {@code https}, {@code mailto} or {@code tel} URI
 * (and {@code ACTION_SENDTO mailto:}, {@code ACTION_DIAL tel:}) opens it with
 * {@code xdg-open} (the {@code droiduin.xdg_open} property names another opener, for tests);
 * <li>{@code ACTION_SEND} and {@code ACTION_SEND_MULTIPLE} are logged and dropped;
 * <li>{@code ACTION_CHOOSER} stands for its {@code EXTRA_INTENT}.
 * </ul>
 * The package manager reports such intents as resolving to Android's chooser activity, so
 * apps that check {@code resolveActivity} before starting one keep the feature.
 */
final class HostIntents {
    private static final String TAG = "HostIntents";

    private HostIntents() {}

    /** What {@code intent} resolves to on the host, or null if it handles no such intent. */
    static ResolveInfo resolve(Intent intent) {
        if (!handles(intent)) {
            return null;
        }
        ApplicationInfo app = new ApplicationInfo();
        app.packageName = "android";
        ActivityInfo info = new ActivityInfo();
        info.applicationInfo = app;
        info.packageName = "android";
        info.name = "com.android.internal.app.ResolverActivity";
        info.exported = true;
        ResolveInfo ri = new ResolveInfo();
        ri.activityInfo = info;
        ri.isDefault = true;
        return ri;
    }

    /** Hands {@code intent} to the host; false if the host handles no such intent. */
    static boolean start(Intent intent) {
        Intent target = unwrap(intent);
        if (target == null || !handles(target)) {
            return false;
        }
        String action = target.getAction();
        if (Intent.ACTION_SEND.equals(action) || Intent.ACTION_SEND_MULTIPLE.equals(action)) {
            Log.i(TAG, "Sharing is not supported on the host; dropped " + target);
            return true;
        }
        String uri = target.getData().toString();
        String opener = System.getProperty("droiduin.xdg_open", "xdg-open");
        Log.i(TAG, "Opening " + uri + " with " + opener);
        try {
            new ProcessBuilder(opener, uri)
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.INHERIT)
                    .start();
        } catch (java.io.IOException e) {
            Log.w(TAG, "Cannot run " + opener + ": " + e);
        }
        return true;
    }

    private static boolean handles(Intent intent) {
        Intent target = unwrap(intent);
        if (target == null || target.getComponent() != null) {
            return false;
        }
        String action = target.getAction();
        if (Intent.ACTION_SEND.equals(action) || Intent.ACTION_SEND_MULTIPLE.equals(action)) {
            return true;
        }
        Uri data = target.getData();
        String scheme = data != null ? data.getScheme() : null;
        if (scheme == null || action == null) {
            return false;
        }
        return switch (action) {
            case Intent.ACTION_VIEW -> switch (scheme) {
                case "http", "https", "mailto", "tel" -> true;
                default -> false;
            };
            case Intent.ACTION_SENDTO -> scheme.equals("mailto");
            case Intent.ACTION_DIAL -> scheme.equals("tel");
            default -> false;
        };
    }

    /** {@code intent}, or what an {@code ACTION_CHOOSER} intent chooses for; null if none. */
    private static Intent unwrap(Intent intent) {
        if (Intent.ACTION_CHOOSER.equals(intent.getAction())) {
            return intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent.class);
        }
        return intent;
    }
}
