package android.app.backup;

/**
 * Android's backup service has no desktop counterpart (an app's data is plain files under the
 * prefix, which the user backs up with the rest of their home), so there is no backup transport:
 * data-changed notices are dropped and restores fail.
 */
public class BackupManager {
    public BackupManager(android.content.Context p0) {
    }
    /** No-op: nothing schedules backups. */
    public void dataChanged() {
    }
    /** No-op: nothing schedules backups. */
    public static void dataChanged(String p0) {
    }
    /** Null: no device's backup is known. */
    public android.os.UserHandle getUserForAncestralSerialNumber(long p0) {
        return null;
    }
    /** -1, the error result: there is no backup to restore from. */
    @Deprecated public int requestRestore(android.app.backup.RestoreObserver p0) {
        return -1;
    }
}
