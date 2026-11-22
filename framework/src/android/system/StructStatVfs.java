package android.system;

/** A {@code struct statvfs}, from {@link Os#statvfs}. */
public final class StructStatVfs {
    public final long f_bavail;
    public final long f_bfree;
    public final long f_blocks;
    public final long f_bsize;
    public final long f_favail;
    public final long f_ffree;
    public final long f_files;
    public final long f_flag;
    public final long f_frsize;
    public final long f_fsid;
    public final long f_namemax;

    public StructStatVfs(long p0, long p1, long p2, long p3, long p4, long p5, long p6, long p7, long p8, long p9, long p10) {
        f_bsize = p0;
        f_frsize = p1;
        f_blocks = p2;
        f_bfree = p3;
        f_bavail = p4;
        f_files = p5;
        f_ffree = p6;
        f_favail = p7;
        f_fsid = p8;
        f_flag = p9;
        f_namemax = p10;
    }
}
