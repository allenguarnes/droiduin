package android.app.backup;

/**
 * An app's backup agent. No backup transport runs on the desktop, so the framework never
 * creates or calls one; apps can still construct their agents and helpers. Full backups
 * ({@link #onFullBackup}, {@link #fullBackupFile}, {@link #onRestoreFile}) are not implemented.
 */
public abstract class BackupAgent extends android.content.ContextWrapper {
    public static final int FLAG_CLIENT_SIDE_ENCRYPTION_ENABLED = 1;
    public static final int FLAG_DEVICE_TO_DEVICE_TRANSFER = 2;
    public static final int TYPE_DIRECTORY = 2;
    public static final int TYPE_FILE = 1;
    public BackupAgent() {
        super(null);
    }
    public final void fullBackupFile(java.io.File p0, android.app.backup.FullBackupDataOutput p1) {
        throw new droiduin.NotImplemented("android.app.backup.BackupAgent#fullBackupFile(java.io.File,android.app.backup.FullBackupDataOutput)");
    }
    public abstract void onBackup(android.os.ParcelFileDescriptor p0, android.app.backup.BackupDataOutput p1, android.os.ParcelFileDescriptor p2) throws java.io.IOException;
    public void onCreate() {
    }
    public void onDestroy() {
    }
    public void onFullBackup(android.app.backup.FullBackupDataOutput p0) throws java.io.IOException {
        throw new droiduin.NotImplemented("android.app.backup.BackupAgent#onFullBackup(android.app.backup.FullBackupDataOutput)");
    }
    public void onQuotaExceeded(long p0, long p1) {
    }
    public abstract void onRestore(android.app.backup.BackupDataInput p0, int p1, android.os.ParcelFileDescriptor p2) throws java.io.IOException;
    public void onRestore(android.app.backup.BackupDataInput p0, long p1, android.os.ParcelFileDescriptor p2) throws java.io.IOException {
        onRestore(p0, (int) p1, p2);
    }
    public void onRestoreFile(android.os.ParcelFileDescriptor p0, long p1, java.io.File p2, int p3, long p4, long p5) throws java.io.IOException {
        throw new droiduin.NotImplemented("android.app.backup.BackupAgent#onRestoreFile(android.os.ParcelFileDescriptor,long,java.io.File,int,long,long)");
    }
    public void onRestoreFinished() {
    }
}
