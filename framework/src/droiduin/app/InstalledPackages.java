package droiduin.app;

/**
 * The installed packages other than the app (natives in
 * crates/droiduin/src/natives/packages.rs): those it sees under Android 11+ package
 * visibility (all of them with {@code QUERY_ALL_PACKAGES} or a target below API 30, else
 * those its manifest's {@code <queries>} names (packages, intents, provider authorities),
 * those it installed or that installed it, and the force-queryable system packages:
 * microG's), who installed a package, an APK file's
 * signer certificates, and installs and uninstalls for its {@link
 * android.content.pm.PackageInstaller}, {@link Installer} and {@link Uninstaller}, which the host checks (the
 * app's "install unknown apps" access; it uninstalls only packages the app installed), and
 * its own App Link states ({@link #linkStates}), and a package's install-time translation
 * ({@link #installedCode}).
 */
public final class InstalledPackages {
    private InstalledPackages() {}

    /** Package name to uid of the packages {@link #visible} last listed. */
    private static final java.util.Map<String, Integer> sUids =
            new java.util.concurrent.ConcurrentHashMap<>();

    /** Package name to APK path of each package the app (its APK {@code ownApk}) sees. */
    static java.util.Map<String, String> visible(String ownApk) {
        java.util.LinkedHashMap<String, String> out = new java.util.LinkedHashMap<>();
        String[] flat = nativeVisible(ownApk);
        for (int i = 0; flat != null && i + 2 < flat.length; i += 3) {
            out.put(flat[i], flat[i + 1]);
            try {
                sUids.put(flat[i], Integer.parseInt(flat[i + 2]));
            } catch (NumberFormatException e) {
                sUids.remove(flat[i]);
            }
        }
        sUids.keySet().retainAll(out.keySet());
        return out;
    }

    /**
     * The uid of a package {@link #visible} listed, or {@code Process.INVALID_UID} when it
     * has none (an install by a version before per-package uids, until its next run).
     */
    static int uid(String packageName) {
        return sUids.getOrDefault(packageName, android.os.Process.INVALID_UID);
    }

    /**
     * The installed package the app sees whose app uid is {@code uid}, or null: the calling
     * package of a call another app made (its uid stamped by the broker), which the app sees
     * once that app bound its service or used its provider, even before {@link #visible}
     * lists it.
     */
    static String packageForUid(int uid) {
        return nativePackageForUid(uid);
    }

    /** The signer certificates of APK file {@code apk} (see {@link PackageSigners}), or null. */
    static String signers(String apk) {
        return nativeSigners(apk);
    }

    /** The installer record of component installs ({@code droiduin component install}, the
     *  hub's Components page): see crates/prefix/src/microg.rs. */
    private static final String COMPONENT_INSTALLER = "droiduin-component";

    /**
     * The package that installed {@code packageName} through its PackageInstaller, or null
     * (also for component packages, which Droiduin itself installs: see
     * {@link #installedByComponent}).
     */
    static String installer(String packageName) {
        String installer = nativeInstaller(packageName);
        return COMPONENT_INSTALLER.equals(installer) || PREINSTALLED.equals(installer)
                ? null : installer;
    }

    /** Whether {@code packageName} is one of Droiduin's preinstalled system packages. */
    static boolean preinstalled(String packageName) {
        return PREINSTALLED.equals(nativeInstaller(packageName));
    }

    /** Whether Droiduin installed {@code packageName} as a component. */
    static boolean installedByComponent(String packageName) {
        return COMPONENT_INSTALLER.equals(nativeInstaller(packageName));
    }

    /** The installer packages.list records for them (crates/prefix/src/preinstalled.rs). */
    private static final String PREINSTALLED = "droiduin-preinstalled";

    /**
     * For one of microG's packages that Droiduin Hub's Components page installed, the
     * certificate SHA-256 (lowercase hex) its signer must have for its signature rule (see
     * {@link PackageSigners#component}); else null.
     */
    static String microgCertPin(String packageName) {
        return nativeMicrogCertPin(packageName);
    }

    /** Whether app {@code packageName} has the "install unknown apps" access. */
    static boolean canInstall(String packageName) {
        return nativeCanInstall(packageName);
    }

    /**
     * Installs APK files {@code apks} (a base APK and its splits, or splits of an installed
     * package) for app {@code me}: null, else why it was not. {@code confirm}: the user
     * confirms it whatever installed the package before (an install intent, {@link Installer}).
     */
    public static String install(String[] apks, String me, boolean confirm) {
        return nativeInstall(apks, me, confirm);
    }

    /**
     * Uninstalls {@code packageName} for app {@code me}, then broadcasts
     * {@code PACKAGE_REMOVED} and {@code PACKAGE_FULLY_REMOVED} to the app as the system does:
     * null, else why it was not.
     */
    public static String uninstall(String packageName, String me) {
        String error = nativeUninstall(packageName, me);
        if (error == null) {
            for (String action : new String[] {android.content.Intent.ACTION_PACKAGE_REMOVED,
                    android.content.Intent.ACTION_PACKAGE_FULLY_REMOVED}) {
                Broadcasts.send(new android.content.Intent(action,
                        android.net.Uri.fromParts("package", packageName, null))
                        .putExtra(android.content.Intent.EXTRA_UID, android.os.Process.myUid())
                        .putExtra(android.content.Intent.EXTRA_DATA_REMOVED, true));
            }
        }
        return error;
    }

    /**
     * Installed package {@code packageName}'s App Link states: whether the user lets it open
     * web links (1 or 0), then each of {@code hosts}' {@code DomainVerificationUserState}
     * state (verified against its site at install, or chosen by the user); null if unknown.
     */
    public static int[] linkStates(String packageName, String[] hosts) {
        return nativeLinkStates(packageName, hosts);
    }

    /**
     * Installed package {@code apk}'s (its base APK's) install-time translation: its jar, or
     * "" when that is not current (a translator update the package has not been translated
     * for yet), then the file names of the shared library jars beside framework.jar it was
     * translated with; null when it has none.
     */
    static String[] installedCode(String apk) {
        return nativeInstalledCode(apk);
    }

    private static native String[] nativeVisible(String ownApk);

    private static native String[] nativeInstalledCode(String apk);

    private static native int[] nativeLinkStates(String packageName, String[] hosts);

    private static native String nativeSigners(String apk);

    private static native String nativeInstaller(String packageName);

    private static native String nativeMicrogCertPin(String packageName);

    private static native boolean nativeCanInstall(String packageName);

    private static native String nativeInstall(String[] apks, String me, boolean confirm);

    private static native String nativeUninstall(String packageName, String me);

    private static native String nativePackageForUid(int uid);
}
