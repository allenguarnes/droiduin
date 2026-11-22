package android.content;

/**
 * Identifier for an application component: a package name plus a class name.
 * Parcels as two strings (package, class); a null component as a null package.
 */
public final class ComponentName implements java.lang.Cloneable, java.lang.Comparable<android.content.ComponentName>, android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.content.ComponentName> CREATOR =
            new android.os.Parcelable.Creator<>() {
                @Override
                public ComponentName createFromParcel(android.os.Parcel in) {
                    return new ComponentName(in);
                }
                @Override
                public ComponentName[] newArray(int size) {
                    return new ComponentName[size];
                }
            };
    public ComponentName(String pkg, String cls) {
        if (pkg == null) throw new NullPointerException("package name is null");
        if (cls == null) throw new NullPointerException("class name is null");
        mPackage = pkg;
        mClass = cls;
    }
    public ComponentName(android.content.Context pkg, String cls) {
        this(pkg.getPackageName(), cls);
    }
    public ComponentName(android.content.Context pkg, Class<?> cls) {
        this(pkg.getPackageName(), cls.getName());
    }
    public ComponentName(android.os.Parcel p0) {
        this(p0.readString(), p0.readString());
    }
    public android.content.ComponentName clone() {
        return new ComponentName(mPackage, mClass);
    }
    public int compareTo(android.content.ComponentName that) {
        int v = mPackage.compareTo(that.mPackage);
        return v != 0 ? v : mClass.compareTo(that.mClass);
    }
    public static android.content.ComponentName createRelative(String pkg, String cls) {
        if (cls.isEmpty()) {
            throw new IllegalArgumentException("class name cannot be empty");
        }
        return new ComponentName(pkg, cls.charAt(0) == '.' ? pkg + cls : cls);
    }
    public static android.content.ComponentName createRelative(android.content.Context pkg, String cls) {
        return createRelative(pkg.getPackageName(), cls);
    }
    public int describeContents() {
        return 0;
    }
    public String flattenToShortString() {
        return mPackage + "/" + getShortClassName();
    }
    public String flattenToString() {
        return mPackage + "/" + mClass;
    }
    public String getClassName() {
        return mClass;
    }
    public String getPackageName() {
        return mPackage;
    }
    public String getShortClassName() {
        if (mClass.startsWith(mPackage)) {
            int pn = mPackage.length();
            if (mClass.length() > pn && mClass.charAt(pn) == '.') {
                return mClass.substring(pn);
            }
        }
        return mClass;
    }
    public static android.content.ComponentName readFromParcel(android.os.Parcel p0) {
        String pkg = p0.readString();
        return pkg != null ? new ComponentName(pkg, p0.readString()) : null;
    }
    public String toShortString() {
        return "{" + mPackage + "/" + mClass + "}";
    }
    public static android.content.ComponentName unflattenFromString(String str) {
        int sep = str.indexOf('/');
        if (sep < 0 || (sep + 1) >= str.length()) {
            return null;
        }
        String pkg = str.substring(0, sep);
        String cls = str.substring(sep + 1);
        if (cls.length() > 0 && cls.charAt(0) == '.') {
            cls = pkg + cls;
        }
        return new ComponentName(pkg, cls);
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        p0.writeString(mPackage);
        p0.writeString(mClass);
    }
    public static void writeToParcel(android.content.ComponentName p0, android.os.Parcel p1) {
        if (p0 != null) {
            p0.writeToParcel(p1, 0);
        } else {
            p1.writeString(null);
        }
    }

    private final String mPackage;
    private final String mClass;

    @Override
    public boolean equals(Object obj) {
        return obj instanceof ComponentName other
                && mPackage.equals(other.mPackage) && mClass.equals(other.mClass);
    }

    @Override
    public int hashCode() {
        return mPackage.hashCode() + mClass.hashCode();
    }

    @Override
    public String toString() {
        return "ComponentInfo{" + mPackage + "/" + mClass + "}";
    }
}
