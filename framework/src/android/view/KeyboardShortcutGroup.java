package android.view;

/** A labelled list of {@link KeyboardShortcutInfo}s for the shortcuts helper. */
public final class KeyboardShortcutGroup implements android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.view.KeyboardShortcutGroup> CREATOR =
            new android.os.Parcelable.Creator<>() {
                @Override
                public KeyboardShortcutGroup createFromParcel(android.os.Parcel in) {
                    CharSequence label =
                            android.text.TextUtils.CHAR_SEQUENCE_CREATOR.createFromParcel(in);
                    return new KeyboardShortcutGroup(label,
                            in.createTypedArrayList(KeyboardShortcutInfo.CREATOR));
                }
                @Override
                public KeyboardShortcutGroup[] newArray(int size) {
                    return new KeyboardShortcutGroup[size];
                }
            };

    private final CharSequence mLabel;
    private final java.util.List<KeyboardShortcutInfo> mItems;

    public KeyboardShortcutGroup(CharSequence p0, java.util.List<android.view.KeyboardShortcutInfo> p1) {
        mLabel = p0;
        mItems = new java.util.ArrayList<>(java.util.Objects.requireNonNull(p1));
    }
    public KeyboardShortcutGroup(CharSequence p0) {
        this(p0, java.util.Collections.emptyList());
    }
    public void addItem(android.view.KeyboardShortcutInfo p0) {
        mItems.add(p0);
    }
    public int describeContents() {
        return 0;
    }
    public java.util.List<android.view.KeyboardShortcutInfo> getItems() {
        return mItems;
    }
    public CharSequence getLabel() {
        return mLabel;
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        android.text.TextUtils.writeToParcel(mLabel, p0, p1);
        p0.writeTypedList(mItems);
    }
}
