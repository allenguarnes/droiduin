package android.os;

import java.io.File;

/**
 * Android's storage layout inside the Droiduin prefix: {@code /data} is the prefix's
 * {@code data/}, {@code /system} its {@code system/}, and the primary external storage
 * ({@code /sdcard}, {@code /storage/emulated/0}) is {@code data/media/0/}, shared by the
 * prefix's apps as on Android. Nothing maps to the user's home directory. External storage is
 * always mounted, emulated and not removable, and every app manages it (no storage
 * permissions are enforced).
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

    public Environment() {
    }

    /**
     * Roots the layout at the prefix whose {@code data/} directory is {@code dataDirectory}.
     */
    @droiduin.Internal
    public static void setDataDirectory(File dataDirectory) {
        sDataDirectory = dataDirectory.getAbsoluteFile();
    }

    private static File data() {
        File d = sDataDirectory;
        if (d == null) {
            throw new IllegalStateException("no Droiduin prefix: the launcher did not run");
        }
        return d;
    }

    /** {@code path} with {@code ..}/{@code .} removed, for containment checks. */
    /** Android path prefixes and the prefix directories they map to ({@link #hostPath}). */
    private static final String[] ANDROID_ROOTS = {
        "/storage/emulated/0", "/storage/self/primary", "/sdcard", "/mnt/sdcard", "/data",
        "/system",
    };

    /**
     * The host file for an absolute Android path: {@code /data} is the prefix's data
     * directory, the primary external storage ({@code /storage/emulated/0}, {@code /sdcard})
     * the prefix's {@code data/media/0} and {@code /system} its system directory. Other paths,
     * and paths already inside the prefix, are returned as they are.
     */
    @droiduin.Internal
    public static File hostPath(String path) {
        File file = new File(path);
        File root = data().getParentFile();
        if (!file.isAbsolute() || isUnder(file, root)) {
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
                return rest.isEmpty() ? dir : new File(dir, rest.substring(1));
            }
        }
        return file;
    }

    private static boolean isUnder(File path, File dir) {
        return path.getAbsoluteFile().toPath().normalize().startsWith(dir.toPath());
    }

    public static java.io.File getDataDirectory() {
        return data();
    }
    public static java.io.File getDownloadCacheDirectory() {
        return new File(data(), "cache");
    }
    public static java.io.File getExternalStorageDirectory() {
        File dir = new File(data(), "media/0");
        dir.mkdirs();
        return dir;
    }
    public static java.io.File getExternalStoragePublicDirectory(String p0) {
        // TODO(shared storage mapping): when the storage permission is Allow
        // (droiduin.app.Permissions.STORAGE answered "allow"), map the shared folder to the
        // user's real one; Allow privately keeps it in the prefix, as both do for now.
        return new File(getExternalStorageDirectory(), p0);
    }
    public static String getExternalStorageState() {
        return MEDIA_MOUNTED;
    }
    public static String getExternalStorageState(java.io.File p0) {
        return isUnder(p0, getExternalStorageDirectory()) ? MEDIA_MOUNTED : MEDIA_UNKNOWN;
    }
    public static java.io.File getRootDirectory() {
        return new File(data().getParentFile(), "system");
    }
    public static java.io.File getStorageDirectory() {
        throw new droiduin.NotImplemented("android.os.Environment#getStorageDirectory()");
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

    private static void requireExternal(File path) {
        if (!isUnder(path, getExternalStorageDirectory())) {
            throw new IllegalArgumentException("Failed to find storage device at " + path);
        }
    }
}
