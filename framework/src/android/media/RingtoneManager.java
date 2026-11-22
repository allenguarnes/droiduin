package android.media;

/**
 * Default sounds. The "default" URIs are the {@code Settings.System} ones; each resolves to the
 * sound stored under its setting, else to the host's freedesktop sound theme file for that
 * type, else to nothing (silent). There is no media library of sounds: the picker cursor is
 * empty.
 */
public class RingtoneManager {
    public static final String ACTION_RINGTONE_PICKER = "android.intent.action.RINGTONE_PICKER";
    public static final String EXTRA_RINGTONE_DEFAULT_URI = "android.intent.extra.ringtone.DEFAULT_URI";
    public static final String EXTRA_RINGTONE_EXISTING_URI = "android.intent.extra.ringtone.EXISTING_URI";
    @Deprecated public static final String EXTRA_RINGTONE_INCLUDE_DRM = "android.intent.extra.ringtone.INCLUDE_DRM";
    public static final String EXTRA_RINGTONE_PICKED_URI = "android.intent.extra.ringtone.PICKED_URI";
    public static final String EXTRA_RINGTONE_SHOW_DEFAULT = "android.intent.extra.ringtone.SHOW_DEFAULT";
    public static final String EXTRA_RINGTONE_SHOW_SILENT = "android.intent.extra.ringtone.SHOW_SILENT";
    public static final String EXTRA_RINGTONE_TITLE = "android.intent.extra.ringtone.TITLE";
    public static final String EXTRA_RINGTONE_TYPE = "android.intent.extra.ringtone.TYPE";
    public static final int ID_COLUMN_INDEX = 0;
    public static final int TITLE_COLUMN_INDEX = 1;
    public static final int TYPE_ALARM = 4;
    public static final int TYPE_ALL = 7;
    public static final int TYPE_NOTIFICATION = 2;
    public static final int TYPE_RINGTONE = 1;
    public static final int URI_COLUMN_INDEX = 2;

    private static final String SOUNDS = "/usr/share/sounds/freedesktop/stereo/";

    private final android.content.Context mContext;
    private int mType = TYPE_RINGTONE;
    private boolean mStopPrevious = true;

    public RingtoneManager(android.app.Activity p0) {
        this((android.content.Context) p0);
    }
    public RingtoneManager(android.content.Context p0) {
        mContext = p0;
    }
    public static android.net.Uri getActualDefaultRingtoneUri(android.content.Context p0, int p1) {
        String key = settingFor(p1);
        if (key == null) {
            return null;
        }
        String stored = android.provider.Settings.System.getString(p0.getContentResolver(), key);
        if (stored != null) {
            return stored.isEmpty() ? null : android.net.Uri.parse(stored);
        }
        String name = (p1 & TYPE_RINGTONE) != 0 ? "phone-incoming-call.oga"
                : (p1 & TYPE_NOTIFICATION) != 0 ? "message-new-instant.oga" : "alarm-clock-elapsed.oga";
        java.io.File file = new java.io.File(SOUNDS + name);
        return file.isFile() ? android.net.Uri.fromFile(file) : null;
    }
    public android.database.Cursor getCursor() {
        return new android.database.MatrixCursor(new String[] {"_id", "title", "uri", "title_key"});
    }
    public static int getDefaultType(android.net.Uri p0) {
        if (android.provider.Settings.System.DEFAULT_RINGTONE_URI.equals(p0)) {
            return TYPE_RINGTONE;
        }
        if (android.provider.Settings.System.DEFAULT_NOTIFICATION_URI.equals(p0)) {
            return TYPE_NOTIFICATION;
        }
        if (android.provider.Settings.System.DEFAULT_ALARM_ALERT_URI.equals(p0)) {
            return TYPE_ALARM;
        }
        return -1;
    }
    public static android.net.Uri getDefaultUri(int p0) {
        if ((p0 & TYPE_RINGTONE) != 0) {
            return android.provider.Settings.System.DEFAULT_RINGTONE_URI;
        }
        if ((p0 & TYPE_NOTIFICATION) != 0) {
            return android.provider.Settings.System.DEFAULT_NOTIFICATION_URI;
        }
        if ((p0 & TYPE_ALARM) != 0) {
            return android.provider.Settings.System.DEFAULT_ALARM_ALERT_URI;
        }
        return null;
    }
    @Deprecated public boolean getIncludeDrm() {
        return false;
    }
    public android.media.Ringtone getRingtone(int p0) {
        return null;
    }
    public static android.media.Ringtone getRingtone(android.content.Context p0, android.net.Uri p1) {
        return new Ringtone(p0, p1);
    }
    public int getRingtonePosition(android.net.Uri p0) {
        return -1;
    }
    public android.net.Uri getRingtoneUri(int p0) {
        return null;
    }
    public boolean getStopPreviousRingtone() {
        return mStopPrevious;
    }
    public static android.net.Uri getValidRingtoneUri(android.content.Context p0) {
        return getActualDefaultRingtoneUri(p0, TYPE_RINGTONE);
    }
    public boolean hasHapticChannels(int p0) {
        return false;
    }
    public static boolean hasHapticChannels(android.net.Uri p0) {
        return false;
    }
    public static boolean hasHapticChannels(android.content.Context p0, android.net.Uri p1) {
        return false;
    }
    public int inferStreamType() {
        return mType == TYPE_ALARM ? AudioManager.STREAM_ALARM
                : mType == TYPE_NOTIFICATION ? AudioManager.STREAM_NOTIFICATION : AudioManager.STREAM_RING;
    }
    public static boolean isDefault(android.net.Uri p0) {
        return getDefaultType(p0) != -1;
    }
    public static android.content.res.AssetFileDescriptor openDefaultRingtoneUri(android.content.Context p0, android.net.Uri p1) throws java.io.FileNotFoundException {
        android.net.Uri actual = getActualDefaultRingtoneUri(p0, getDefaultType(p1));
        if (actual == null) {
            throw new java.io.FileNotFoundException(String.valueOf(p1));
        }
        if ("file".equals(actual.getScheme())) {
            return new android.content.res.AssetFileDescriptor(android.os.ParcelFileDescriptor.open(
                    new java.io.File(actual.getPath()), android.os.ParcelFileDescriptor.MODE_READ_ONLY),
                    0, android.content.res.AssetFileDescriptor.UNKNOWN_LENGTH);
        }
        return p0.getContentResolver().openAssetFileDescriptor(actual, "r");
    }
    public static void setActualDefaultRingtoneUri(android.content.Context p0, int p1, android.net.Uri p2) {
        String key = settingFor(p1);
        if (key != null) {
            android.provider.Settings.System.putString(p0.getContentResolver(), key, p2 == null ? "" : p2.toString());
        }
    }
    @Deprecated public void setIncludeDrm(boolean p0) {
    }
    public void setStopPreviousRingtone(boolean p0) {
        mStopPrevious = p0;
    }
    public void setType(int p0) {
        mType = p0;
    }
    public void stopPreviousRingtone() {
        // getRingtone(int) hands out none (the cursor is empty), so nothing is playing.
    }

    /** The {@code Settings.System} key of the default sound of {@code type}, or null. */
    private static String settingFor(int type) {
        if ((type & TYPE_RINGTONE) != 0) {
            return android.provider.Settings.System.RINGTONE;
        }
        if ((type & TYPE_NOTIFICATION) != 0) {
            return android.provider.Settings.System.NOTIFICATION_SOUND;
        }
        if ((type & TYPE_ALARM) != 0) {
            return android.provider.Settings.System.ALARM_ALERT;
        }
        return null;
    }
}
