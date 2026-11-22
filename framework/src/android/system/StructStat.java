package android.system;

/** A {@code struct stat}, from {@link Os#stat} and {@link Os#lstat}. */
public final class StructStat {
    public final android.system.StructTimespec st_atim;
    public final long st_atime;
    public final long st_blksize;
    public final long st_blocks;
    public final android.system.StructTimespec st_ctim;
    public final long st_ctime;
    public final long st_dev;
    public final int st_gid;
    public final long st_ino;
    public final int st_mode;
    public final android.system.StructTimespec st_mtim;
    public final long st_mtime;
    public final long st_nlink;
    public final long st_rdev;
    public final long st_size;
    public final int st_uid;

    public StructStat(long p0, long p1, int p2, long p3, int p4, int p5, long p6, long p7, long p8, long p9, long p10, long p11, long p12) {
        this(p0, p1, p2, p3, p4, p5, p6, p7, new StructTimespec(p8, 0),
                new StructTimespec(p9, 0), new StructTimespec(p10, 0), p11, p12);
    }
    public StructStat(long p0, long p1, int p2, long p3, int p4, int p5, long p6, long p7, android.system.StructTimespec p8, android.system.StructTimespec p9, android.system.StructTimespec p10, long p11, long p12) {
        st_dev = p0;
        st_ino = p1;
        st_mode = p2;
        st_nlink = p3;
        st_uid = p4;
        st_gid = p5;
        st_rdev = p6;
        st_size = p7;
        st_atim = p8;
        st_mtim = p9;
        st_ctim = p10;
        st_atime = p8.tv_sec;
        st_mtime = p9.tv_sec;
        st_ctime = p10.tv_sec;
        st_blksize = p11;
        st_blocks = p12;
    }

    @Override
    public String toString() {
        return "StructStat{st_dev=" + st_dev + ", st_ino=" + st_ino + ", st_mode=" + st_mode
                + ", st_nlink=" + st_nlink + ", st_uid=" + st_uid + ", st_gid=" + st_gid
                + ", st_rdev=" + st_rdev + ", st_size=" + st_size + ", st_atim=" + st_atim
                + ", st_mtim=" + st_mtim + ", st_ctim=" + st_ctim + ", st_blksize=" + st_blksize
                + ", st_blocks=" + st_blocks + "}";
    }
}
