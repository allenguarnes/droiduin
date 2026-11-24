package android.service.quicksettings;

/**
 * A quick settings tile's state. The value class works; {@link #updateTile} has no panel to
 * send it to (no {@code TileService} is ever bound here, so apps don't get a tile).
 */
public final class Tile implements android.os.Parcelable {
    public static final int STATE_ACTIVE = 2;
    public static final int STATE_INACTIVE = 1;
    public static final int STATE_UNAVAILABLE = 0;

    private android.graphics.drawable.Icon mIcon;
    private CharSequence mLabel;
    private CharSequence mDefaultLabel;
    private CharSequence mSubtitle;
    private CharSequence mContentDescription;
    private CharSequence mStateDescription;
    private android.app.PendingIntent mPendingIntent;
    private int mState = STATE_ACTIVE;

    Tile() {
    }

    public android.app.PendingIntent getActivityLaunchForClick() {
        return mPendingIntent;
    }

    public CharSequence getContentDescription() {
        return mContentDescription;
    }

    public android.graphics.drawable.Icon getIcon() {
        return mIcon;
    }

    public CharSequence getLabel() {
        return mLabel != null ? mLabel : mDefaultLabel;
    }

    public int getState() {
        return mState;
    }

    public CharSequence getStateDescription() {
        return mStateDescription;
    }

    public CharSequence getSubtitle() {
        return mSubtitle;
    }

    public void setActivityLaunchForClick(android.app.PendingIntent pendingIntent) {
        if (pendingIntent != null && !pendingIntent.isActivity()) {
            throw new IllegalArgumentException();
        }
        mPendingIntent = pendingIntent;
    }

    public void setContentDescription(CharSequence contentDescription) {
        mContentDescription = contentDescription;
    }

    public void setIcon(android.graphics.drawable.Icon icon) {
        mIcon = icon;
    }

    public void setLabel(CharSequence label) {
        mLabel = label;
    }

    public void setState(int state) {
        mState = state;
    }

    public void setStateDescription(CharSequence stateDescription) {
        mStateDescription = stateDescription;
    }

    public void setSubtitle(CharSequence subtitle) {
        mSubtitle = subtitle;
    }

    /** Nothing to update: there is no quick settings panel. */
    public void updateTile() {
    }

    @Override
    public int describeContents() {
        return 0;
    }

    @Override
    public void writeToParcel(android.os.Parcel dest, int flags) {
        dest.writeParcelable(mIcon, flags);
        dest.writeParcelable(mPendingIntent, flags);
        dest.writeInt(mState);
        android.text.TextUtils.writeToParcel(mLabel, dest, flags);
        android.text.TextUtils.writeToParcel(mDefaultLabel, dest, flags);
        android.text.TextUtils.writeToParcel(mSubtitle, dest, flags);
        android.text.TextUtils.writeToParcel(mContentDescription, dest, flags);
        android.text.TextUtils.writeToParcel(mStateDescription, dest, flags);
    }

    public static final android.os.Parcelable.Creator<Tile> CREATOR =
            new android.os.Parcelable.Creator<>() {
                @Override
                public Tile createFromParcel(android.os.Parcel source) {
                    Tile t = new Tile();
                    t.mIcon = source.readParcelable(null, android.graphics.drawable.Icon.class);
                    t.mPendingIntent = source.readParcelable(null, android.app.PendingIntent.class);
                    t.mState = source.readInt();
                    android.os.Parcelable.Creator<CharSequence> text =
                            android.text.TextUtils.CHAR_SEQUENCE_CREATOR;
                    t.mLabel = text.createFromParcel(source);
                    t.mDefaultLabel = text.createFromParcel(source);
                    t.mSubtitle = text.createFromParcel(source);
                    t.mContentDescription = text.createFromParcel(source);
                    t.mStateDescription = text.createFromParcel(source);
                    return t;
                }

                @Override
                public Tile[] newArray(int size) {
                    return new Tile[size];
                }
            };
}
