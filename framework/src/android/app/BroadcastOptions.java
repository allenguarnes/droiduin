package android.app;

/**
 * Options for a broadcast, carried as a Bundle. Stored only: broadcasts here go to the app's
 * own receivers at once, so deferral and delivery-group policies have nothing to change.
 */
public class BroadcastOptions {
    public static final int DEFERRAL_POLICY_DEFAULT = 0;
    public static final int DEFERRAL_POLICY_NONE = 1;
    public static final int DEFERRAL_POLICY_UNTIL_ACTIVE = 2;
    public static final int DELIVERY_GROUP_POLICY_ALL = 0;
    public static final int DELIVERY_GROUP_POLICY_MOST_RECENT = 1;

    private static final String KEY_DEFERRAL = "android:broadcast.deferralPolicy";
    private static final String KEY_GROUP_POLICY = "android:broadcast.deliveryGroupPolicy";
    private static final String KEY_GROUP_KEY = "android:broadcast.deliveryGroupMatchingKey";
    private static final String KEY_SHARE_IDENTITY = "android:broadcast.shareIdentity";

    private int mDeferralPolicy = DEFERRAL_POLICY_DEFAULT;
    private int mDeliveryGroupPolicy = DELIVERY_GROUP_POLICY_ALL;
    private String mDeliveryGroupMatchingKey;
    private boolean mShareIdentity;

    BroadcastOptions() {
    }
    public void clearDeferralPolicy() {
        mDeferralPolicy = DEFERRAL_POLICY_DEFAULT;
    }
    public void clearDeliveryGroupMatchingKey() {
        mDeliveryGroupMatchingKey = null;
    }
    public void clearDeliveryGroupPolicy() {
        mDeliveryGroupPolicy = DELIVERY_GROUP_POLICY_ALL;
    }
    public static android.app.BroadcastOptions fromBundle(android.os.Bundle p0) {
        BroadcastOptions o = new BroadcastOptions();
        o.mDeferralPolicy = p0.getInt(KEY_DEFERRAL, DEFERRAL_POLICY_DEFAULT);
        o.mDeliveryGroupPolicy = p0.getInt(KEY_GROUP_POLICY, DELIVERY_GROUP_POLICY_ALL);
        o.mDeliveryGroupMatchingKey = p0.getString(KEY_GROUP_KEY);
        o.mShareIdentity = p0.getBoolean(KEY_SHARE_IDENTITY);
        return o;
    }
    public int getDeferralPolicy() {
        return mDeferralPolicy;
    }
    public String getDeliveryGroupMatchingKey() {
        return mDeliveryGroupMatchingKey;
    }
    public int getDeliveryGroupPolicy() {
        return mDeliveryGroupPolicy;
    }
    public boolean isShareIdentityEnabled() {
        return mShareIdentity;
    }
    public static android.app.BroadcastOptions makeBasic() {
        return new BroadcastOptions();
    }
    public android.app.BroadcastOptions setDeferralPolicy(int p0) {
        mDeferralPolicy = p0;
        return this;
    }
    /** AOSP: the key is {@code namespace:key}. */
    public android.app.BroadcastOptions setDeliveryGroupMatchingKey(String p0, String p1) {
        java.util.Objects.requireNonNull(p0);
        java.util.Objects.requireNonNull(p1);
        mDeliveryGroupMatchingKey = p0 + ":" + p1;
        return this;
    }
    public android.app.BroadcastOptions setDeliveryGroupPolicy(int p0) {
        mDeliveryGroupPolicy = p0;
        return this;
    }
    public android.app.BroadcastOptions setShareIdentityEnabled(boolean p0) {
        mShareIdentity = p0;
        return this;
    }
    public android.os.Bundle toBundle() {
        android.os.Bundle b = new android.os.Bundle();
        if (mDeferralPolicy != DEFERRAL_POLICY_DEFAULT) {
            b.putInt(KEY_DEFERRAL, mDeferralPolicy);
        }
        if (mDeliveryGroupPolicy != DELIVERY_GROUP_POLICY_ALL) {
            b.putInt(KEY_GROUP_POLICY, mDeliveryGroupPolicy);
        }
        if (mDeliveryGroupMatchingKey != null) {
            b.putString(KEY_GROUP_KEY, mDeliveryGroupMatchingKey);
        }
        if (mShareIdentity) {
            b.putBoolean(KEY_SHARE_IDENTITY, true);
        }
        return b;
    }
}
