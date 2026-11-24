package android.view;

/**
 * The URI permissions a drop grants, held until {@link #release}. Drags carry no URI grants
 * here (see {@code Activity.requestDragAndDropPermissions}), so an instance holds none and
 * releasing it changes nothing; it parcels as an empty grant.
 */
public final class DragAndDropPermissions implements android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.view.DragAndDropPermissions> CREATOR =
            new android.os.Parcelable.Creator<>() {
                @Override
                public DragAndDropPermissions createFromParcel(android.os.Parcel in) {
                    in.readInt();
                    return new DragAndDropPermissions();
                }

                @Override
                public DragAndDropPermissions[] newArray(int size) {
                    return new DragAndDropPermissions[size];
                }
            };

    DragAndDropPermissions() {
    }

    public int describeContents() {
        return 0;
    }

    /** Revokes the grants; there are none. */
    public void release() {
    }

    public void writeToParcel(android.os.Parcel dest, int flags) {
        dest.writeInt(0);
    }
}
