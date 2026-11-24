package android.app.backup;

/**
 * A backup agent built from {@link BackupHelper}s by key prefix (AOSP's dispatcher). The
 * helpers are kept; backing up and restoring through them needs a backup transport, which
 * the desktop has not.
 */
public class BackupAgentHelper extends android.app.backup.BackupAgent {
    private final java.util.TreeMap<String, BackupHelper> mHelpers = new java.util.TreeMap<>();
    public BackupAgentHelper() {
    }
    public void addHelper(String p0, android.app.backup.BackupHelper p1) {
        mHelpers.put(p0, p1);
    }
    public void onBackup(android.os.ParcelFileDescriptor p0, android.app.backup.BackupDataOutput p1, android.os.ParcelFileDescriptor p2) throws java.io.IOException {
        throw new droiduin.NotImplemented("android.app.backup.BackupAgentHelper#onBackup(android.os.ParcelFileDescriptor,android.app.backup.BackupDataOutput,android.os.ParcelFileDescriptor)");
    }
    public void onRestore(android.app.backup.BackupDataInput p0, int p1, android.os.ParcelFileDescriptor p2) throws java.io.IOException {
        throw new droiduin.NotImplemented("android.app.backup.BackupAgentHelper#onRestore(android.app.backup.BackupDataInput,int,android.os.ParcelFileDescriptor)");
    }
}
