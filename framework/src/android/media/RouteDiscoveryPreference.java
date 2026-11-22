package android.media;

/**
 * Which route features a router client wants discovered. Kept as given: there are no route
 * providers to discover anything (see {@link MediaRouter2}). Not parcelable here.
 */
public final class RouteDiscoveryPreference implements android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.media.RouteDiscoveryPreference> CREATOR = null;
    private final java.util.List<String> mPreferredFeatures;
    private final boolean mShouldPerformActiveScan;
    RouteDiscoveryPreference(Builder builder) {
        mPreferredFeatures = java.util.List.copyOf(builder.mPreferredFeatures);
        mShouldPerformActiveScan = builder.mActiveScan;
    }
    public int describeContents() {
        return 0;
    }
    public java.util.List<java.lang.String> getPreferredFeatures() {
        return mPreferredFeatures;
    }
    public boolean shouldPerformActiveScan() {
        return mShouldPerformActiveScan;
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        throw new droiduin.NotImplemented("android.media.RouteDiscoveryPreference#writeToParcel(android.os.Parcel,int)");
    }
    @Override
    public boolean equals(Object o) {
        return o instanceof RouteDiscoveryPreference other
                && mPreferredFeatures.equals(other.mPreferredFeatures)
                && mShouldPerformActiveScan == other.mShouldPerformActiveScan;
    }
    @Override
    public int hashCode() {
        return java.util.Objects.hash(mPreferredFeatures, mShouldPerformActiveScan);
    }
    @Override
    public String toString() {
        return "RouteDiscoveryRequest{ preferredFeatures={" + String.join(", ", mPreferredFeatures)
                + "}, activeScan=" + mShouldPerformActiveScan + " }";
    }
    public static final class Builder {
        private java.util.List<String> mPreferredFeatures;
        private boolean mActiveScan;
        public Builder(java.util.List<java.lang.String> preferredFeatures, boolean activeScan) {
            setPreferredFeatures(preferredFeatures);
            mActiveScan = activeScan;
        }
        public Builder(android.media.RouteDiscoveryPreference preference) {
            java.util.Objects.requireNonNull(preference, "preference must not be null");
            mPreferredFeatures = preference.mPreferredFeatures;
            mActiveScan = preference.mShouldPerformActiveScan;
        }
        public android.media.RouteDiscoveryPreference build() {
            return new RouteDiscoveryPreference(this);
        }
        /** AOSP: features are kept without null or empty entries. */
        public android.media.RouteDiscoveryPreference.Builder setPreferredFeatures(java.util.List<java.lang.String> preferredFeatures) {
            java.util.Objects.requireNonNull(preferredFeatures, "preferredFeatures must not be null");
            mPreferredFeatures = new java.util.ArrayList<>();
            for (String f : preferredFeatures) {
                if (f != null && !f.isEmpty()) {
                    mPreferredFeatures.add(f);
                }
            }
            return this;
        }
        public android.media.RouteDiscoveryPreference.Builder setShouldPerformActiveScan(boolean activeScan) {
            mActiveScan = activeScan;
            return this;
        }
    }
}
