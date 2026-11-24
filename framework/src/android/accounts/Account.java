package android.accounts;

import android.os.Parcel;
import android.text.TextUtils;

/** An account name and type, as AOSP's value class (equality by both). */
public class Account implements android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.accounts.Account> CREATOR =
            new Creator<Account>() {
                public Account createFromParcel(Parcel source) {
                    return new Account(source);
                }
                public Account[] newArray(int size) {
                    return new Account[size];
                }
            };
    public final String name;
    public final String type;
    /** AOSP's hidden access id; carried through parcels, never issued here. */
    private final String mAccessId;

    public Account(String p0, String p1) {
        if (TextUtils.isEmpty(p0)) {
            throw new IllegalArgumentException("the name must not be empty: " + p0);
        }
        if (TextUtils.isEmpty(p1)) {
            throw new IllegalArgumentException("the type must not be empty: " + p1);
        }
        name = p0;
        type = p1;
        mAccessId = null;
    }

    public Account(android.os.Parcel p0) {
        name = p0.readString();
        type = p0.readString();
        if (TextUtils.isEmpty(name)) {
            throw new android.os.BadParcelableException("the name must not be empty: " + name);
        }
        if (TextUtils.isEmpty(type)) {
            throw new android.os.BadParcelableException("the type must not be empty: " + type);
        }
        mAccessId = p0.readString();
    }

    public int describeContents() {
        return 0;
    }

    public void writeToParcel(android.os.Parcel p0, int p1) {
        p0.writeString(name);
        p0.writeString(type);
        p0.writeString(mAccessId);
    }

    @Override
    public boolean equals(Object o) {
        return o == this || o instanceof Account a && name.equals(a.name) && type.equals(a.type);
    }

    @Override
    public int hashCode() {
        return 31 * (31 * 17 + name.hashCode()) + type.hashCode();
    }

    @Override
    public String toString() {
        return "Account {name=" + name + ", type=" + type + "}";
    }
}
