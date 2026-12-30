package android.os;

import java.io.File;

/**
 * Android's storage layout inside the Droiduin prefix: {@code /data} is the prefix's
 * {@code data/}, {@code /system} its {@code system/}, and the primary external storage
 * ({@code /sdcard}, {@code /storage/emulated/0}) is {@code data/media/0/}. External storage is
 * always mounted, emulated and not removable.
 *
 * <p>What {@code data/media/0} holds follows the app's storage permission, set up at launch by
 * {@code droiduin run}: with Allow, the shared storage with the user's folders (Download,
 * Pictures, ...) mapped in; otherwise storage of the app's own. Inside the sandbox the mounts
 * do this, so Java and native code see the same files. Without it (no user namespaces) the
 * launcher passes {@code droiduin.storage} (the directory backing external storage) and
 * {@code droiduin.storage.<Folder>} (a mapped folder), which this class and
 * {@link #hostPath} follow. The app's own dirs ({@code Android/data/<pkg>},
 * {@code Android/obb/<pkg>}, {@code Android/media/<pkg>}) stay in {@code data/media/0} in every mode, as the sandbox keeps
 * them ({@link #appStorageDir}).
 *
 * <p>Where the launcher mapped Android's paths ({@code droiduin.android_paths}: sandboxed or
 * Full access) every method reports them, as Android does ({@code /data},
 * {@code /storage/emulated/0}, {@code /system}, the app's {@code /data/user/0/<pkg>}), never
 * the prefix's host paths, which name the user's home: the files are the same there. The
 * framework's own host paths come from {@link #prefixDataDirectory}.
 */
public class Environment {
    public static String DIRECTORY_ALARMS = "Alarms";
    public static String DIRECTORY_AUDIOBOOKS = "Audiobooks";
    public static String DIRECTORY_DCIM = "DCIM";
    public static String DIRECTORY_DOCUMENTS = "Documents";
    public static String DIRECTORY_DOWNLOADS = "Download";
    public static String DIRECTORY_MOVIES = "Movies";
    public static String DIRECTORY_MUSIC = "Music";
    public static String DIRECTORY_NOTIFICATIONS = "Notifications";
    public static String DIRECTORY_PICTURES = "Pictures";
    public static String DIRECTORY_PODCASTS = "Podcasts";
    public static String DIRECTORY_RECORDINGS = "Recordings";
    public static String DIRECTORY_RINGTONES = "Ringtones";
    public static String DIRECTORY_SCREENSHOTS = "Screenshots";
    public static final String MEDIA_BAD_REMOVAL = "bad_removal";
    public static final String MEDIA_CHECKING = "checking";
    public static final String MEDIA_EJECTING = "ejecting";
    public static final String MEDIA_MOUNTED = "mounted";
    public static final String MEDIA_MOUNTED_READ_ONLY = "mounted_ro";
    public static final String MEDIA_NOFS = "nofs";
    public static final String MEDIA_REMOVED = "removed";
    public static final String MEDIA_SHARED = "shared";
    public static final String MEDIA_UNKNOWN = "unknown";
    public static final String MEDIA_UNMOUNTABLE = "unmountable";
    public static final String MEDIA_UNMOUNTED = "unmounted";

    /** The prefix's {@code data/} directory; set by the launcher before app code runs. */
    private static volatile File sDataDirectory;
    /** The app's package; set with {@link #sDataDirectory}. */
    private static volatile String sPackageName;

    /** Whether the launcher mapped Android's paths (see the class docs). */
    private static final boolean ANDROID_PATHS =
            "1".equals(System.getProperty("droiduin.android_paths"));
    /** Android's primary external storage, where {@link #ANDROID_PATHS} shows it. */
    private static final File EMULATED = new File("/storage/emulated/0");

    /**
     * Dirs of shared storage where each app has one of its own ({@code <dir>/<pkg>}), kept in
     * {@code data/media/0} whatever the storage permission (the sandbox's {@code OWN_DIRS}).
     */
    private static final String[] OWN_DIRS = {"Android/data", "Android/obb", "Android/media"};

    public Environment() {
    }

    /**
     * Roots the layout at the prefix whose {@code data/} directory is {@code dataDirectory},
     * for the app {@code packageName}.
     */
    @droiduin.Internal
    public static void setDataDirectory(File dataDirectory, String packageName) {
        sDataDirectory = dataDirectory.getAbsoluteFile();
        sPackageName = packageName;
    }

    /**
     * App {@code packageName}'s dir in shared storage dir {@code dir} (such as
     * {@code Android/data}): {@code <dir>/<pkg>} in {@code data/media/0} for its own dirs
     * ({@link #OWN_DIRS}), else in the external storage it sees.
     */
    @droiduin.Internal
    public static File appStorageDir(String dir, String packageName) {
        File storage = !ANDROID_PATHS && java.util.Arrays.asList(OWN_DIRS).contains(dir)
                ? new File(data(), "media/0") : getExternalStorageDirectory();
        return new File(storage, dir + "/" + packageName);
    }

    /**
     * The prefix's {@code data/} directory on the host, for the framework's own use (what it
     * hands to host programs); never for the app, which gets {@link #getDataDirectory}.
     */
    @droiduin.Internal
    public static File prefixDataDirectory() {
        return data();
    }

    /**
     * App {@code packageName}'s data directory as the app sees it: {@code /data/user/0/<pkg>}
     * with Android's paths (as Android reports it), else in the prefix.
     */
    @droiduin.Internal
    public static File appDataDirectory(String packageName) {
        return ANDROID_PATHS ? new File("/data/user/0/" + packageName)
                : new File(data(), "data/" + packageName);
    }

    /**
     * This process's own app data directory as the app sees it, using the package name
     * (never the process name, which differs in secondary processes like {@code .unstable}).
     */
    @droiduin.Internal
    public static File ownDataDirectory() {
        String pkg = sPackageName;
        return appDataDirectory(pkg != null && !pkg.isEmpty() ? pkg : Process.myProcessName());
    }

    private static File data() {
        File d = sDataDirectory;
        if (d == null) {
            throw new IllegalStateException("no Droiduin prefix: the launcher did not run");
        }
        return d;
    }

    /** Android path prefixes and the prefix directories they map to ({@link #hostPath}). */
    private static final String[] ANDROID_ROOTS = {
        "/storage/emulated/0", "/storage/self/primary", "/sdcard", "/mnt/sdcard", "/data",
        "/system",
    };

    /**
     * The host file for an absolute Android path: {@code /data} is the prefix's data
     * directory, the primary external storage ({@code /storage/emulated/0}, {@code /sdcard})
     * the prefix's {@code data/media/0} (or the folders and storage the launcher's properties
     * name, see the class docs; the app's own dirs, {@link #appStorageDir}) and
     * {@code /system} its system directory. Other paths, paths already inside the prefix,
     * and every path where the launcher mapped Android's paths are returned as they are.
     */
    @droiduin.Internal
    public static File hostPath(String path) {
        File file = new File(path);
        File root = data().getParentFile();
        if (ANDROID_PATHS || !file.isAbsolute() || isUnder(file, root)) {
            return file;
        }
        String norm = file.toPath().normalize().toString();
        for (String android : ANDROID_ROOTS) {
            if (norm.equals(android) || norm.startsWith(android + "/")) {
                File dir = switch (android) {
                    case "/data" -> data();
                    case "/system" -> getRootDirectory();
                    default -> getExternalStorageDirectory();
                };
                String rest = norm.substring(android.length());
                if (!android.equals("/data") && !android.equals("/system") && !rest.isEmpty()) {
                    File own = ownDir(rest);
                    if (own != null) {
                        return own;
                    }
                    int slash = rest.indexOf('/', 1);
                    String folder = slash < 0 ? rest.substring(1) : rest.substring(1, slash);
                    String mapped = mappedFolder(folder);
                    if (mapped != null) {
                        return slash < 0 ? new File(mapped)
                                : new File(mapped, rest.substring(slash + 1));
                    }
                }
                return rest.isEmpty() ? dir : new File(dir, rest.substring(1));
            }
        }
        return file;
    }

    /**
     * The host file for {@code rest} (a path under external storage, from its leading
     * {@code /}) when it is in one of the app's own dirs, else null.
     */
    private static File ownDir(String rest) {
        String pkg = sPackageName;
        if (pkg == null) {
            return null;
        }
        for (String dir : OWN_DIRS) {
            String own = "/" + dir + "/" + pkg;
            if (rest.equals(own) || rest.startsWith(own + "/")) {
                File base = appStorageDir(dir, pkg);
                return rest.length() == own.length() ? base
                        : new File(base, rest.substring(own.length() + 1));
            }
        }
        return null;
    }

    private static boolean isUnder(File path, File dir) {
        return path.getAbsoluteFile().toPath().normalize().startsWith(dir.toPath());
    }

    public static java.io.File getDataDirectory() {
        return ANDROID_PATHS ? new File("/data") : data();
    }
    public static java.io.File getDownloadCacheDirectory() {
        return new File(getDataDirectory(), "cache");
    }
    public static java.io.File getExternalStorageDirectory() {
        if (ANDROID_PATHS) {
            return EMULATED;
        }
        String storage = System.getProperty("droiduin.storage");
        File dir = storage != null ? new File(storage) : new File(data(), "media/0");
        dir.mkdirs();
        return dir;
    }
    public static java.io.File getExternalStoragePublicDirectory(String p0) {
        String mapped = ANDROID_PATHS ? null : mappedFolder(p0);
        return mapped != null ? new File(mapped) : new File(getExternalStorageDirectory(), p0);
    }

    /** The host folder a shared folder maps to without the sandbox's mounts, or null. */
    private static String mappedFolder(String name) {
        return name == null || name.isEmpty() ? null
                : System.getProperty("droiduin.storage." + name);
    }
    public static String getExternalStorageState() {
        return MEDIA_MOUNTED;
    }
    public static String getExternalStorageState(java.io.File p0) {
        return isExternal(p0) ? MEDIA_MOUNTED : MEDIA_UNKNOWN;
    }
    public static java.io.File getRootDirectory() {
        return ANDROID_PATHS ? new File("/system") : new File(data().getParentFile(), "system");
    }
    public static java.io.File getStorageDirectory() {
        return new File("/storage");
    }
    @Deprecated public static String getStorageState(java.io.File p0) {
        return getExternalStorageState(p0);
    }
    public static boolean isExternalStorageEmulated() {
        return true;
    }
    public static boolean isExternalStorageEmulated(java.io.File p0) {
        requireExternal(p0);
        return true;
    }
    public static boolean isExternalStorageLegacy() {
        return false;
    }
    public static boolean isExternalStorageLegacy(java.io.File p0) {
        requireExternal(p0);
        return false;
    }
    public static boolean isExternalStorageManager() {
        return true;
    }
    public static boolean isExternalStorageManager(java.io.File p0) {
        requireExternal(p0);
        return true;
    }
    public static boolean isExternalStorageRemovable() {
        return false;
    }
    public static boolean isExternalStorageRemovable(java.io.File p0) {
        requireExternal(p0);
        return false;
    }

    /**
     * Whether {@code path} is in the primary external storage: under the dir that backs it,
     * or with Android's paths, any of its names ({@code /sdcard}, {@code /storage/self/primary}).
     */
    @droiduin.Internal
    public static boolean isExternal(File path) {
        if (isUnder(path, getExternalStorageDirectory())) {
            return true;
        }
        if (ANDROID_PATHS) {
            for (String alias : new String[] {"/storage/self/primary", "/sdcard"}) {
                if (isUnder(path, new File(alias))) {
                    return true;
                }
            }
        }
        return false;
    }

    private static void requireExternal(File path) {
        if (!isExternal(path)) {
            throw new IllegalArgumentException("Failed to find storage device at " + path);
        }
    }
}
