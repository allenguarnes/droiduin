package android.media;

/**
 * A media route's description. No route provider runs here, so the framework lists none (see
 * {@link MediaRouter2}); apps may build their own. Not parcelable here.
 */
public final class MediaRoute2Info implements android.os.Parcelable {
    public static final int CONNECTION_STATE_CONNECTED = 2;
    public static final int CONNECTION_STATE_CONNECTING = 1;
    public static final int CONNECTION_STATE_DISCONNECTED = 0;
    public static final android.os.Parcelable.Creator<android.media.MediaRoute2Info> CREATOR = null;
    public static final String FEATURE_LIVE_AUDIO = "android.media.route.feature.LIVE_AUDIO";
    public static final String FEATURE_LIVE_VIDEO = "android.media.route.feature.LIVE_VIDEO";
    public static final String FEATURE_REMOTE_AUDIO_PLAYBACK = "android.media.route.feature.REMOTE_AUDIO_PLAYBACK";
    public static final String FEATURE_REMOTE_PLAYBACK = "android.media.route.feature.REMOTE_PLAYBACK";
    public static final String FEATURE_REMOTE_VIDEO_PLAYBACK = "android.media.route.feature.REMOTE_VIDEO_PLAYBACK";
    public static final int FLAG_ROUTING_TYPE_REMOTE = 4;
    public static final int FLAG_ROUTING_TYPE_SYSTEM_AUDIO = 1;
    public static final int PLAYBACK_VOLUME_FIXED = 0;
    public static final int PLAYBACK_VOLUME_VARIABLE = 1;
    public static final int SUITABILITY_STATUS_NOT_SUITABLE_FOR_TRANSFER = 2;
    public static final int SUITABILITY_STATUS_SUITABLE_FOR_DEFAULT_TRANSFER = 0;
    public static final int SUITABILITY_STATUS_SUITABLE_FOR_MANUAL_TRANSFER = 1;
    public static final int TYPE_AUX_LINE = 19;
    public static final int TYPE_BLE_HEADSET = 26;
    public static final int TYPE_BLUETOOTH_A2DP = 8;
    public static final int TYPE_BUILTIN_SPEAKER = 2;
    public static final int TYPE_DOCK = 13;
    public static final int TYPE_GROUP = 2000;
    public static final int TYPE_HDMI = 9;
    public static final int TYPE_HDMI_ARC = 10;
    public static final int TYPE_HDMI_EARC = 29;
    public static final int TYPE_HEARING_AID = 23;
    public static final int TYPE_LINE_ANALOG = 5;
    public static final int TYPE_LINE_DIGITAL = 6;
    public static final int TYPE_MULTICHANNEL_SPEAKER_GROUP = 32;
    public static final int TYPE_REMOTE_AUDIO_VIDEO_RECEIVER = 1003;
    public static final int TYPE_REMOTE_CAR = 1008;
    public static final int TYPE_REMOTE_COMPUTER = 1006;
    public static final int TYPE_REMOTE_GAME_CONSOLE = 1007;
    public static final int TYPE_REMOTE_SMARTPHONE = 1010;
    public static final int TYPE_REMOTE_SMARTWATCH = 1009;
    public static final int TYPE_REMOTE_SPEAKER = 1002;
    public static final int TYPE_REMOTE_TABLET = 1004;
    public static final int TYPE_REMOTE_TABLET_DOCKED = 1005;
    public static final int TYPE_REMOTE_TV = 1001;
    public static final int TYPE_UNKNOWN = 0;
    public static final int TYPE_USB_ACCESSORY = 12;
    public static final int TYPE_USB_DEVICE = 11;
    public static final int TYPE_USB_HEADSET = 22;
    public static final int TYPE_WIRED_HEADPHONES = 4;
    public static final int TYPE_WIRED_HEADSET = 3;
    /** A frozen copy of the builder this route was built from. */
    private final Builder mValues;

    MediaRoute2Info(Builder values) {
        mValues = values;
    }
    public int describeContents() {
        return 0;
    }
    public String getClientPackageName() {
        return mValues.mClientPackageName;
    }
    public int getConnectionState() {
        return mValues.mConnectionState;
    }
    public java.util.Set<java.lang.String> getDeduplicationIds() {
        return java.util.Set.copyOf(mValues.mDeduplicationIds);
    }
    public CharSequence getDescription() {
        return mValues.mDescription;
    }
    public android.os.Bundle getExtras() {
        return mValues.mExtras == null ? null : new android.os.Bundle(mValues.mExtras);
    }
    public java.util.List<java.lang.String> getFeatures() {
        return java.util.List.copyOf(mValues.mFeatures);
    }
    public android.net.Uri getIconUri() {
        return mValues.mIconUri;
    }
    public String getId() {
        return mValues.mId;
    }
    public CharSequence getName() {
        return mValues.mName;
    }
    public java.util.List<java.util.Set<java.lang.String>> getRequiredPermissions() {
        return java.util.List.copyOf(mValues.mRequiredPermissions);
    }
    public int getSuitabilityStatus() {
        return mValues.mSuitabilityStatus;
    }
    public int getSupportedRoutingTypes() {
        return mValues.mSupportedRoutingTypes;
    }
    public int getType() {
        return mValues.mType;
    }
    public int getVolume() {
        return mValues.mVolume;
    }
    public int getVolumeHandling() {
        return mValues.mVolumeHandling;
    }
    public int getVolumeMax() {
        return mValues.mVolumeMax;
    }
    public boolean isSystemRoute() {
        return false;
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        throw new droiduin.NotImplemented("android.media.MediaRoute2Info#writeToParcel(android.os.Parcel,int)");
    }
    @Override
    public boolean equals(Object o) {
        return o instanceof MediaRoute2Info other && mValues.key().equals(other.mValues.key());
    }
    @Override
    public int hashCode() {
        return mValues.key().hashCode();
    }
    @Override
    public String toString() {
        return "MediaRoute2Info{ id=" + mValues.mId + ", name=" + mValues.mName + ", type="
                + mValues.mType + ", features=" + mValues.mFeatures + " }";
    }
    public static final class Builder {
        private String mId;
        private CharSequence mName;
        private java.util.List<String> mFeatures = new java.util.ArrayList<>();
        private String mClientPackageName;
        private int mConnectionState;
        private java.util.Set<String> mDeduplicationIds = java.util.Set.of();
        private CharSequence mDescription;
        private android.os.Bundle mExtras;
        private android.net.Uri mIconUri;
        private java.util.List<java.util.Set<String>> mRequiredPermissions = java.util.List.of();
        private int mSuitabilityStatus = SUITABILITY_STATUS_SUITABLE_FOR_DEFAULT_TRANSFER;
        private int mSupportedRoutingTypes = FLAG_ROUTING_TYPE_REMOTE;
        private int mType = TYPE_UNKNOWN;
        private int mVolume;
        private int mVolumeHandling = PLAYBACK_VOLUME_FIXED;
        private int mVolumeMax;

        private Builder copy() {
            Builder b = new Builder(mId, mName);
            b.mFeatures = new java.util.ArrayList<>(mFeatures);
            b.mClientPackageName = mClientPackageName;
            b.mConnectionState = mConnectionState;
            b.mDeduplicationIds = mDeduplicationIds;
            b.mDescription = mDescription;
            b.mExtras = mExtras == null ? null : new android.os.Bundle(mExtras);
            b.mIconUri = mIconUri;
            b.mRequiredPermissions = mRequiredPermissions;
            b.mSuitabilityStatus = mSuitabilityStatus;
            b.mSupportedRoutingTypes = mSupportedRoutingTypes;
            b.mType = mType;
            b.mVolume = mVolume;
            b.mVolumeHandling = mVolumeHandling;
            b.mVolumeMax = mVolumeMax;
            return b;
        }

        /** The fields equality compares (extras left out, as Bundles have no equals). */
        private java.util.List<Object> key() {
            return java.util.Arrays.asList(mId, String.valueOf(mName), mFeatures,
                    mClientPackageName, mConnectionState, mDeduplicationIds,
                    String.valueOf(mDescription), mIconUri, mRequiredPermissions,
                    mSuitabilityStatus, mSupportedRoutingTypes, mType, mVolume,
                    mVolumeHandling, mVolumeMax);
        }

        public Builder(String p0, CharSequence p1) {
            if (android.text.TextUtils.isEmpty(p0)) {
                throw new IllegalArgumentException("id must not be empty");
            }
            if (android.text.TextUtils.isEmpty(p1)) {
                throw new IllegalArgumentException("name must not be empty");
            }
            mId = p0;
            mName = p1;
        }
        public Builder(android.media.MediaRoute2Info p0) {
            this(p0.mValues.mId, p0.mValues.mName);
            final Builder c = p0.mValues.copy();
            mFeatures = c.mFeatures;
            mClientPackageName = c.mClientPackageName;
            mConnectionState = c.mConnectionState;
            mDeduplicationIds = c.mDeduplicationIds;
            mDescription = c.mDescription;
            mExtras = c.mExtras;
            mIconUri = c.mIconUri;
            mRequiredPermissions = c.mRequiredPermissions;
            mSuitabilityStatus = c.mSuitabilityStatus;
            mSupportedRoutingTypes = c.mSupportedRoutingTypes;
            mType = c.mType;
            mVolume = c.mVolume;
            mVolumeHandling = c.mVolumeHandling;
            mVolumeMax = c.mVolumeMax;
        }
        public android.media.MediaRoute2Info.Builder addFeature(String p0) {
            if (android.text.TextUtils.isEmpty(p0)) {
                throw new IllegalArgumentException("feature must not be null or empty");
            }
            mFeatures.add(p0);
            return this;
        }
        public android.media.MediaRoute2Info.Builder addFeatures(java.util.Collection<java.lang.String> p0) {
            java.util.Objects.requireNonNull(p0, "features must not be null");
            for (String f : p0) {
                addFeature(f);
            }
            return this;
        }
        public android.media.MediaRoute2Info build() {
            return new MediaRoute2Info(copy());
        }
        public android.media.MediaRoute2Info.Builder clearFeatures() {
            mFeatures = new java.util.ArrayList<>();
            return this;
        }
        public android.media.MediaRoute2Info.Builder setClientPackageName(String p0) {
            mClientPackageName = p0;
            return this;
        }
        public android.media.MediaRoute2Info.Builder setConnectionState(int p0) {
            mConnectionState = p0;
            return this;
        }
        public android.media.MediaRoute2Info.Builder setDeduplicationIds(java.util.Set<java.lang.String> p0) {
            mDeduplicationIds = java.util.Set.copyOf(p0);
            return this;
        }
        public android.media.MediaRoute2Info.Builder setDescription(CharSequence p0) {
            mDescription = p0;
            return this;
        }
        public android.media.MediaRoute2Info.Builder setExtras(android.os.Bundle p0) {
            mExtras = p0 == null ? null : new android.os.Bundle(p0);
            return this;
        }
        public android.media.MediaRoute2Info.Builder setIconUri(android.net.Uri p0) {
            mIconUri = p0;
            return this;
        }
        public android.media.MediaRoute2Info.Builder setRequiredPermissions(java.util.Set<java.lang.String> p0) {
            mRequiredPermissions = java.util.List.of(java.util.Set.copyOf(p0));
            return this;
        }
        public android.media.MediaRoute2Info.Builder setRequiredPermissions(java.util.List<java.util.Set<java.lang.String>> p0) {
            mRequiredPermissions = java.util.List.copyOf(p0);
            return this;
        }
        public android.media.MediaRoute2Info.Builder setSuitabilityStatus(int p0) {
            mSuitabilityStatus = p0;
            return this;
        }
        public android.media.MediaRoute2Info.Builder setSupportedRoutingTypes(int p0) {
            mSupportedRoutingTypes = p0;
            return this;
        }
        public android.media.MediaRoute2Info.Builder setType(int p0) {
            mType = p0;
            return this;
        }
        public android.media.MediaRoute2Info.Builder setVisibilityPublic() {
            // Visibility only matters to other apps' routers; there are none.
            return this;
        }
        public android.media.MediaRoute2Info.Builder setVisibilityRestricted(java.util.Set<java.lang.String> p0) {
            // Visibility only matters to other apps' routers; there are none.
            return this;
        }
        public android.media.MediaRoute2Info.Builder setVolume(int p0) {
            mVolume = p0;
            return this;
        }
        public android.media.MediaRoute2Info.Builder setVolumeHandling(int p0) {
            mVolumeHandling = p0;
            return this;
        }
        public android.media.MediaRoute2Info.Builder setVolumeMax(int p0) {
            mVolumeMax = p0;
            return this;
        }
    }
}
