package droiduin.app;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.graphics.Bitmap;
import android.graphics.drawable.Icon;
import android.util.Log;

import java.io.File;
import java.io.IOException;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/**
 * Shortcuts the app pins ({@link ShortcutManager#requestPinShortcut}), which become entries
 * of their own in the app menu once the user adds them in Droiduin's dialog, outside the app
 * (the natives: {@code crate::consent}, {@code crate::pinned_shortcuts}): the dialog reads
 * the shortcut's {@code pinned} record from the store {@link ShortcutManager} keeps and the
 * icons staged here, in {@code <data dir>/.droiduin_shortcut_icons/<action id>/<size>.png}.
 * Also the legacy {@code INSTALL_SHORTCUT} broadcast, which asks the same way.
 */
public final class PinnedShortcuts {
    static {
        droiduin.Native.bind(PinnedShortcuts.class);
    }

    private static final String TAG = "ShortcutManager";
    /** The launcher's broadcast apps sent before {@code requestPinShortcut}. */
    public static final String ACTION_INSTALL_SHORTCUT =
            "com.android.launcher.action.INSTALL_SHORTCUT";
    /** The desktop's icon sizes, px (as {@code desktop::ICON_SIZES}). */
    private static final int[] ICON_SIZES = {48, 96, 192, 512};

    private PinnedShortcuts() {}

    /** Asks the user to add the shortcut {@code id}; blocks until they answer. */
    static native boolean nativeRequest(String id);

    private static native String[] nativePinned();

    /** The ids of the app's pinned shortcuts. */
    public static Set<String> pinned() {
        try {
            return new HashSet<>(Arrays.asList(nativePinned()));
        } catch (UnsatisfiedLinkError e) {
            return new HashSet<>(); // no launcher natives (unit tests)
        }
    }

    /** Asks the user to add {@code id}, as its store record has it; whether it is pinned. */
    public static boolean request(String id) {
        try {
            return nativeRequest(id);
        } catch (UnsatisfiedLinkError e) {
            return false;
        }
    }

    /**
     * Renders {@code shortcut}'s icon for the desktop into its staging dir in {@code dataDir},
     * replacing what was staged; nothing staged when it has no icon or it can't be drawn.
     */
    public static void stageIcons(Context context, ShortcutInfo shortcut, File dataDir) {
        File dir = new File(dataDir, ".droiduin_shortcut_icons/" + actionId(shortcut.getId()));
        File[] old = dir.listFiles();
        if (old != null) {
            for (File f : old) {
                f.delete();
            }
        }
        Icon icon = shortcut.getIcon();
        if (icon == null) {
            dir.delete();
            return;
        }
        if (!dir.isDirectory() && !dir.mkdirs()) {
            Log.w(TAG, "No dir for the icon of shortcut " + shortcut.getId());
            return;
        }
        String[] paths = new String[ICON_SIZES.length];
        for (int i = 0; i < paths.length; i++) {
            paths[i] = new File(dir, ICON_SIZES[i] + ".png").getPath();
        }
        try {
            if (AppIcon.exportIcon(context, icon, ICON_SIZES, paths)) {
                return;
            }
            Log.w(TAG, "Icon of shortcut " + shortcut.getId() + " not drawable");
        } catch (IOException | RuntimeException e) {
            Log.w(TAG, "Icon of shortcut " + shortcut.getId() + " not drawn: " + e);
        }
        for (String p : paths) {
            new File(p).delete();
        }
    }

    /**
     * The legacy {@code INSTALL_SHORTCUT} broadcast ({@code EXTRA_SHORTCUT_INTENT}, its
     * {@code _NAME} and its {@code _ICON} bitmap or {@code _ICON_RESOURCE}) as a pin request,
     * its intent's action {@code VIEW} when unset (as Launcher3). Its id is derived from the
     * intent, so the same shortcut asked again is the same one. Ignored from apps targeting
     * API 26 or higher, as on Android 8+ (the broadcast became private to the launcher).
     */
    public static void installLegacy(Context context, Intent broadcast) {
        int api = context.getApplicationInfo().targetSdkVersion;
        if (api >= 26) {
            Log.w(TAG, "INSTALL_SHORTCUT ignored: the app targets API " + api);
            return;
        }
        Intent target = broadcast.getParcelableExtra(Intent.EXTRA_SHORTCUT_INTENT);
        CharSequence name = broadcast.getCharSequenceExtra(Intent.EXTRA_SHORTCUT_NAME);
        if (target == null || name == null || name.length() == 0) {
            Log.w(TAG, "INSTALL_SHORTCUT without an intent or a name ignored");
            return;
        }
        target = new Intent(target);
        if (target.getAction() == null) {
            target.setAction(Intent.ACTION_VIEW);
        }
        Icon icon = null;
        Object bitmap = broadcast.getParcelableExtra(Intent.EXTRA_SHORTCUT_ICON);
        Object resource = broadcast.getParcelableExtra(Intent.EXTRA_SHORTCUT_ICON_RESOURCE);
        if (bitmap instanceof Bitmap) {
            icon = Icon.createWithBitmap((Bitmap) bitmap);
        } else if (resource instanceof Intent.ShortcutIconResource) {
            Intent.ShortcutIconResource r = (Intent.ShortcutIconResource) resource;
            int id = context.getPackageName().equals(r.packageName) && r.resourceName != null
                    ? context.getResources().getIdentifier(r.resourceName, null, null) : 0;
            if (id != 0) {
                icon = Icon.createWithResource(context, id);
            }
        }
        String id = "legacy-" + Integer.toHexString(target.toUri(0).hashCode());
        ShortcutInfo.Builder b = new ShortcutInfo.Builder(context, id).setShortLabel(name)
                .setIntent(target);
        if (icon != null) {
            b.setIcon(icon);
        }
        context.getSystemService(ShortcutManager.class).requestPinShortcut(b.build(), null);
    }

    /** As {@code shortcuts::action_id}: ASCII letters and digits kept, other bytes as -XX. */
    static String actionId(String id) {
        StringBuilder out = new StringBuilder(id.length());
        for (byte b : id.getBytes(java.nio.charset.StandardCharsets.UTF_8)) {
            char c = (char) (b & 0xff);
            if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')) {
                out.append(c);
            } else {
                out.append(String.format("-%02X", b & 0xff));
            }
        }
        return out.toString();
    }
}
