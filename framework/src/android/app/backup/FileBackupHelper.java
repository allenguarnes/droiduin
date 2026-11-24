package android.app.backup;

/**
 * A helper that would back up the named files of the app's files directory. Backing up and
 * restoring need a backup transport, which the desktop has not.
 */
public class FileBackupHelper implements android.app.backup.BackupHelper {
    public FileBackupHelper(android.content.Context p0, java.lang.String... p1) {
    }
    public void performBackup(android.os.ParcelFileDescriptor p0, android.app.backup.BackupDataOutput p1, android.os.ParcelFileDescriptor p2) {
        throw new droiduin.NotImplemented("android.app.backup.FileBackupHelper#performBackup(android.os.ParcelFileDescriptor,android.app.backup.BackupDataOutput,android.os.ParcelFileDescriptor)");
    }
    public void restoreEntity(android.app.backup.BackupDataInputStream p0) {
        throw new droiduin.NotImplemented("android.app.backup.FileBackupHelper#restoreEntity(android.app.backup.BackupDataInputStream)");
    }
    public void writeNewStateDescription(android.os.ParcelFileDescriptor p0) {
        throw new droiduin.NotImplemented("android.app.backup.FileBackupHelper#writeNewStateDescription(android.os.ParcelFileDescriptor)");
    }
}
