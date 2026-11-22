package android.view;

/** One keyboard shortcut for the shortcuts helper: a label and a keycode or base character. */
public final class KeyboardShortcutInfo implements android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.view.KeyboardShortcutInfo> CREATOR =
            new android.os.Parcelable.Creator<>() {
                @Override
                public KeyboardShortcutInfo createFromParcel(android.os.Parcel in) {
                    return new KeyboardShortcutInfo(
                            android.text.TextUtils.CHAR_SEQUENCE_CREATOR.createFromParcel(in),
                            (char) in.readInt(), in.readInt(), in.readInt());
                }
                @Override
                public KeyboardShortcutInfo[] newArray(int size) {
                    return new KeyboardShortcutInfo[size];
                }
            };

    private final CharSequence mLabel;
    private final char mBaseCharacter;
    private final int mKeycode;
    private final int mModifiers;

    public KeyboardShortcutInfo(CharSequence p0, int p1, int p2) {
        this(p0, Character.MIN_VALUE, p1, p2);
        if (p1 < KeyEvent.KEYCODE_UNKNOWN || p1 > KeyEvent.getMaxKeyCode()) {
            throw new IllegalArgumentException("Invalid keycode: " + p1);
        }
    }
    public KeyboardShortcutInfo(CharSequence p0, char p1, int p2) {
        this(p0, p1, KeyEvent.KEYCODE_UNKNOWN, p2);
        if (p1 == Character.MIN_VALUE) {
            throw new IllegalArgumentException("Invalid base character");
        }
    }
    private KeyboardShortcutInfo(CharSequence label, char baseCharacter, int keycode,
            int modifiers) {
        mLabel = label;
        mBaseCharacter = baseCharacter;
        mKeycode = keycode;
        mModifiers = modifiers;
    }
    public int describeContents() {
        return 0;
    }
    public char getBaseCharacter() {
        return mBaseCharacter;
    }
    public int getKeycode() {
        return mKeycode;
    }
    public CharSequence getLabel() {
        return mLabel;
    }
    public int getModifiers() {
        return mModifiers;
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        android.text.TextUtils.writeToParcel(mLabel, p0, p1);
        p0.writeInt(mBaseCharacter);
        p0.writeInt(mKeycode);
        p0.writeInt(mModifiers);
    }
}
