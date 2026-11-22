package android.content.pm;

/** A {@code <provider>} of the manifest: plain data. */
public final class ProviderInfo extends android.content.pm.ComponentInfo implements android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.content.pm.ProviderInfo> CREATOR = null;
    public static final int FLAG_SINGLE_USER = 1073741824;
    public String authority;
    public int flags;
    public boolean forceUriPermissions;
    public boolean grantUriPermissions;
    public int initOrder;
    @Deprecated public boolean isSyncable;
    public boolean multiprocess;
    public android.content.pm.PathPermission[] pathPermissions;
    public String readPermission;
    public android.os.PatternMatcher[] uriPermissionPatterns;
    public String writePermission;
    public ProviderInfo() {
    }
    public ProviderInfo(android.content.pm.ProviderInfo p0) {
        super(p0);
        authority = p0.authority;
        readPermission = p0.readPermission;
        writePermission = p0.writePermission;
        grantUriPermissions = p0.grantUriPermissions;
        forceUriPermissions = p0.forceUriPermissions;
        uriPermissionPatterns = p0.uriPermissionPatterns;
        pathPermissions = p0.pathPermissions;
        multiprocess = p0.multiprocess;
        initOrder = p0.initOrder;
        flags = p0.flags;
        isSyncable = p0.isSyncable;
    }
    public int describeContents() {
        return 0;
    }
    public void dump(android.util.Printer p0, String p1) {
        throw new droiduin.NotImplemented("android.content.pm.ProviderInfo#dump(android.util.Printer,java.lang.String)");
    }

    @Override
    public String toString() {
        return "ContentProviderInfo{name=" + authority + " className=" + name + "}";
    }
}
