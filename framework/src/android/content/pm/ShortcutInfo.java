package android.content.pm;

/**
 * A shortcut the app publishes (dynamic shortcuts are kept by the in-process
 * {@link ShortcutManager}). Built with {@link Builder}; the manager returns copies flagged
 * dynamic, for this user. Persons are checked and dropped (only the system's conversation
 * surfaces read them). Capabilities and parceling are not implemented.
 */
public final class ShortcutInfo implements android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.content.pm.ShortcutInfo> CREATOR = null;
    public static final int DISABLED_REASON_APP_CHANGED = 2;
    public static final int DISABLED_REASON_BACKUP_NOT_SUPPORTED = 101;
    public static final int DISABLED_REASON_BY_APP = 1;
    public static final int DISABLED_REASON_NOT_DISABLED = 0;
    public static final int DISABLED_REASON_OTHER_RESTORE_ISSUE = 103;
    public static final int DISABLED_REASON_SIGNATURE_MISMATCH = 102;
    public static final int DISABLED_REASON_UNKNOWN = 3;
    public static final int DISABLED_REASON_VERSION_LOWER = 100;
    public static final String SHORTCUT_CATEGORY_CONVERSATION = "android.shortcut.conversation";
    public static final int SURFACE_LAUNCHER = 1;

    private final String mId;
    private final String mPackageName;
    private final android.content.ComponentName mActivity;
    private final android.graphics.drawable.Icon mIcon;
    private final CharSequence mShortLabel;
    private final CharSequence mLongLabel;
    private final CharSequence mDisabledMessage;
    private final java.util.Set<String> mCategories;
    private final android.content.Intent[] mIntents;
    private final int mRank;
    private final android.os.PersistableBundle mExtras;
    private final android.content.LocusId mLocusId;
    private final int mExcludedSurfaces;
    private final boolean mLongLived;
    private final boolean mDynamic;
    private final boolean mPinned;
    private final boolean mEnabled;
    private final long mLastChangedTimestamp;

    private ShortcutInfo(Builder b) {
        mId = b.mId;
        mPackageName = b.mContext.getPackageName();
        mActivity = b.mActivity;
        mIcon = b.mIcon;
        mShortLabel = b.mShortLabel;
        mLongLabel = b.mLongLabel;
        mDisabledMessage = b.mDisabledMessage;
        mCategories = b.mCategories;
        mIntents = b.mIntents;
        mRank = b.mRank;
        mExtras = b.mExtras;
        mLocusId = b.mLocusId;
        mExcludedSurfaces = b.mExcludedSurfaces;
        mLongLived = b.mLongLived;
        mDynamic = false;
        mPinned = false;
        mEnabled = true;
        mLastChangedTimestamp = 0;
    }

    /**
     * A copy as the manager keeps it: {@code s} with the fields {@code update} sets (AOSP
     * {@code ShortcutInfo.copyNonNullFieldsFrom}; none when null), dynamic, pinned and enabled
     * as given, changed at {@code timestamp}.
     */
    private ShortcutInfo(ShortcutInfo s, ShortcutInfo update, boolean dynamic, boolean pinned,
            boolean enabled, long timestamp) {
        ShortcutInfo u = update != null ? update : s;
        mId = s.mId;
        mPackageName = s.mPackageName;
        mActivity = u.mActivity != null ? u.mActivity : s.mActivity;
        mIcon = u.mIcon != null ? u.mIcon : s.mIcon;
        mShortLabel = u.mShortLabel != null ? u.mShortLabel : s.mShortLabel;
        mLongLabel = u.mLongLabel != null ? u.mLongLabel : s.mLongLabel;
        mDisabledMessage = u.mDisabledMessage != null ? u.mDisabledMessage : s.mDisabledMessage;
        mCategories = u.mCategories != null ? u.mCategories : s.mCategories;
        mIntents = u.mIntents != null ? u.mIntents : s.mIntents;
        mRank = u.mRank != Integer.MAX_VALUE ? u.mRank : s.mRank;
        mExtras = u.mExtras != null ? u.mExtras : s.mExtras;
        mLocusId = u.mLocusId != null ? u.mLocusId : s.mLocusId;
        mExcludedSurfaces = s.mExcludedSurfaces | u.mExcludedSurfaces;
        mLongLived = s.mLongLived || u.mLongLived;
        mDynamic = dynamic;
        mPinned = pinned;
        mEnabled = enabled;
        mLastChangedTimestamp = timestamp;
    }

    /** The copy {@link ShortcutManager} stores and returns for a dynamic shortcut. */
    ShortcutInfo asDynamic(long timestamp) {
        return new ShortcutInfo(this, null, true, false, true, timestamp);
    }

    /** This shortcut with the fields {@code update} sets. */
    ShortcutInfo updatedWith(ShortcutInfo update, long timestamp) {
        return new ShortcutInfo(this, update, mDynamic, mPinned, mEnabled, timestamp);
    }

    /** The copy {@link ShortcutManager} returns: dynamic, pinned and enabled as given. */
    ShortcutInfo withState(boolean dynamic, boolean pinned, boolean enabled) {
        return new ShortcutInfo(this, null, dynamic, pinned, enabled, mLastChangedTimestamp);
    }

    /** The icon (AOSP's hidden {@code getIcon}). */
    @droiduin.Internal
    public android.graphics.drawable.Icon getIcon() {
        return mIcon;
    }

    public static android.content.pm.ShortcutInfo createFromGenericDocument(android.content.Context p0, android.app.appsearch.GenericDocument p1) {
        throw new droiduin.NotImplemented("android.content.pm.ShortcutInfo#createFromGenericDocument(android.content.Context,android.app.appsearch.GenericDocument)");
    }

    public int describeContents() {
        return 0;
    }

    public android.content.ComponentName getActivity() {
        return mActivity;
    }

    public java.util.List<android.content.pm.Capability> getCapabilities() {
        throw new droiduin.NotImplemented("android.content.pm.ShortcutInfo#getCapabilities()");
    }
    public java.util.List<android.content.pm.CapabilityParams> getCapabilityParams(android.content.pm.Capability p0) {
        throw new droiduin.NotImplemented("android.content.pm.ShortcutInfo#getCapabilityParams(android.content.pm.Capability)");
    }

    public java.util.Set<String> getCategories() {
        return mCategories;
    }

    public CharSequence getDisabledMessage() {
        return mDisabledMessage;
    }

    public int getDisabledReason() {
        return DISABLED_REASON_NOT_DISABLED;
    }

    public int getExcludedFromSurfaces() {
        return mExcludedSurfaces;
    }

    public android.os.PersistableBundle getExtras() {
        return mExtras;
    }

    public String getId() {
        return mId;
    }

    /** The last of the intents (the one launched), as a copy. */
    public android.content.Intent getIntent() {
        if (mIntents == null || mIntents.length == 0) {
            return null;
        }
        return new android.content.Intent(mIntents[mIntents.length - 1]);
    }

    public android.content.Intent[] getIntents() {
        if (mIntents == null) {
            return new android.content.Intent[0];
        }
        return cloneIntents(mIntents);
    }

    public long getLastChangedTimestamp() {
        return mLastChangedTimestamp;
    }

    public android.content.LocusId getLocusId() {
        return mLocusId;
    }

    public CharSequence getLongLabel() {
        return mLongLabel;
    }

    public String getPackage() {
        return mPackageName;
    }

    public int getRank() {
        return mRank;
    }

    public CharSequence getShortLabel() {
        return mShortLabel;
    }

    public android.os.UserHandle getUserHandle() {
        return android.os.Process.myUserHandle();
    }

    public boolean hasKeyFieldsOnly() {
        return false;
    }

    public boolean isCached() {
        return false;
    }

    public boolean isDeclaredInManifest() {
        return false;
    }

    public boolean isDynamic() {
        return mDynamic;
    }

    public boolean isEnabled() {
        return mEnabled;
    }

    public boolean isExcludedFromSurfaces(int surface) {
        return (mExcludedSurfaces & surface) != 0;
    }

    public boolean isImmutable() {
        return false;
    }

    public boolean isPinned() {
        return mPinned;
    }

    /** Whether the shortcut has the fields a dynamic one needs (AOSP enforceMandatoryFields). */
    void enforceMandatoryFields() {
        if (mShortLabel == null || mShortLabel.length() == 0) {
            throw new IllegalArgumentException("Short label must be provided");
        }
        if (mIntents == null || mIntents.length == 0) {
            throw new IllegalArgumentException("Shortcut Intent must be provided");
        }
        for (android.content.Intent intent : mIntents) {
            if (intent.getAction() == null) {
                throw new IllegalArgumentException("Shortcut Intent action must be set");
            }
        }
    }

    public void writeToParcel(android.os.Parcel p0, int p1) {
        throw new droiduin.NotImplemented("android.content.pm.ShortcutInfo#writeToParcel(android.os.Parcel,int)");
    }

    @Override
    public String toString() {
        return "ShortcutInfo {id=" + mId + ", packageName=" + mPackageName + ", shortLabel="
                + mShortLabel + (mDynamic ? ", dynamic" : "") + (mPinned ? ", pinned" : "")
                + (mEnabled ? "" : ", disabled") + "}";
    }

    private static android.content.Intent[] cloneIntents(android.content.Intent[] intents) {
        final android.content.Intent[] copy = new android.content.Intent[intents.length];
        for (int i = 0; i < intents.length; i++) {
            copy[i] = new android.content.Intent(intents[i]);
        }
        return copy;
    }

    public static class Builder {
        private final android.content.Context mContext;
        private final String mId;
        private android.content.ComponentName mActivity;
        private android.graphics.drawable.Icon mIcon;
        private CharSequence mShortLabel;
        private CharSequence mLongLabel;
        private CharSequence mDisabledMessage;
        private java.util.Set<String> mCategories;
        private android.content.Intent[] mIntents;
        private int mRank = Integer.MAX_VALUE;
        private android.os.PersistableBundle mExtras;
        private android.content.LocusId mLocusId;
        private int mExcludedSurfaces;
        private boolean mLongLived;

        public Builder(android.content.Context context, String id) {
            mContext = context;
            mId = checkNotEmpty(id, "id cannot be empty");
        }

        public android.content.pm.ShortcutInfo.Builder addCapabilityBinding(android.content.pm.Capability p0, android.content.pm.CapabilityParams p1) {
            throw new droiduin.NotImplemented("android.content.pm.ShortcutInfo.Builder#addCapabilityBinding(android.content.pm.Capability,android.content.pm.CapabilityParams)");
        }

        public ShortcutInfo build() {
            return new ShortcutInfo(this);
        }

        public Builder setActivity(android.content.ComponentName activity) {
            mActivity = java.util.Objects.requireNonNull(activity, "activity cannot be null");
            return this;
        }

        public Builder setCategories(java.util.Set<String> categories) {
            mCategories = categories;
            return this;
        }

        public Builder setDisabledMessage(CharSequence disabledMessage) {
            mDisabledMessage = checkNotEmpty(disabledMessage, "disabledMessage cannot be empty");
            return this;
        }

        public Builder setExcludedFromSurfaces(int surfaces) {
            mExcludedSurfaces = surfaces;
            return this;
        }

        public Builder setExtras(android.os.PersistableBundle extras) {
            mExtras = extras;
            return this;
        }

        public Builder setIcon(android.graphics.drawable.Icon icon) {
            mIcon = icon;
            return this;
        }

        public Builder setIntent(android.content.Intent intent) {
            return setIntents(new android.content.Intent[] {intent});
        }

        public Builder setIntents(android.content.Intent[] intents) {
            java.util.Objects.requireNonNull(intents, "intents cannot be null");
            if (intents.length == 0) {
                throw new IllegalArgumentException("intents cannot be empty");
            }
            for (android.content.Intent intent : intents) {
                java.util.Objects.requireNonNull(intent, "intents cannot contain null");
            }
            mIntents = cloneIntents(intents);
            return this;
        }

        public Builder setLocusId(android.content.LocusId locusId) {
            mLocusId = java.util.Objects.requireNonNull(locusId, "locusId cannot be null");
            return this;
        }

        public Builder setLongLabel(CharSequence longLabel) {
            mLongLabel = checkNotEmpty(longLabel, "longLabel cannot be empty");
            return this;
        }

        public Builder setLongLived(boolean londLived) {
            mLongLived = londLived;
            return this;
        }

        public android.content.pm.ShortcutInfo.Builder setPerson(android.app.Person p0) {
            throw new droiduin.NotImplemented("android.content.pm.ShortcutInfo.Builder#setPerson(android.app.Person)");
        }
        public android.content.pm.ShortcutInfo.Builder setPersons(android.app.Person[] p0) {
            java.util.Objects.requireNonNull(p0, "persons cannot be null");
            for (android.app.Person person : p0) {
                java.util.Objects.requireNonNull(person, "persons cannot contain null");
            }
            // Only the system's conversation surfaces read persons; none exist here.
            return this;
        }

        public Builder setRank(int rank) {
            if (rank < 0) {
                throw new IllegalArgumentException("Rank cannot be negative or bigger than MAX_RANK");
            }
            mRank = rank;
            return this;
        }

        public Builder setShortLabel(CharSequence shortLabel) {
            mShortLabel = checkNotEmpty(shortLabel, "shortLabel cannot be empty");
            return this;
        }

        /** Stored nowhere: no launcher shows a starting window. */
        public Builder setStartingTheme(int themeResId) {
            return this;
        }

        private static <T extends CharSequence> T checkNotEmpty(T s, String message) {
            if (s == null || s.length() == 0) {
                throw new IllegalArgumentException(message);
            }
            return s;
        }
    }
}
