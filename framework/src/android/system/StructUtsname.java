package android.system;

/** A {@code struct utsname}, from {@link Os#uname}. */
public final class StructUtsname {
    public final String machine;
    public final String nodename;
    public final String release;
    public final String sysname;
    public final String version;

    public StructUtsname(String p0, String p1, String p2, String p3, String p4) {
        sysname = p0;
        nodename = p1;
        release = p2;
        version = p3;
        machine = p4;
    }

    @Override
    public String toString() {
        return "StructUtsname{sysname=" + sysname + ", nodename=" + nodename + ", release="
                + release + ", version=" + version + ", machine=" + machine + "}";
    }
}
