package android.telephony;

/**
 * A SIM or eSIM subscription's description. There is no modem, so {@link SubscriptionManager}
 * lists none and the framework never makes one; this is AOSP's value class for those an app
 * gets from a parcel, with its defaults for absent values (invalid ids, no country, no icon).
 */
public class SubscriptionInfo implements android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.telephony.SubscriptionInfo> CREATOR =
            new android.os.Parcelable.Creator<>() {
                @Override
                public SubscriptionInfo createFromParcel(android.os.Parcel in) {
                    SubscriptionInfo s = new SubscriptionInfo();
                    s.mId = in.readInt();
                    s.mIccId = in.readString();
                    s.mSimSlotIndex = in.readInt();
                    s.mDisplayName = in.readCharSequence();
                    s.mCarrierName = in.readCharSequence();
                    s.mIconTint = in.readInt();
                    s.mNumber = in.readString();
                    s.mDataRoaming = in.readInt();
                    s.mMcc = in.readString();
                    s.mMnc = in.readString();
                    s.mCountryIso = in.readString();
                    s.mEmbedded = in.readBoolean();
                    s.mOpportunistic = in.readBoolean();
                    s.mGroupUuid = in.readTypedObject(android.os.ParcelUuid.CREATOR);
                    s.mCarrierId = in.readInt();
                    s.mType = in.readInt();
                    s.mCardId = in.readInt();
                    s.mPortIndex = in.readInt();
                    s.mUsageSetting = in.readInt();
                    s.mOnlyNonTerrestrial = in.readBoolean();
                    s.mServiceCapabilities = in.readInt();
                    return s;
                }

                @Override
                public SubscriptionInfo[] newArray(int size) {
                    return new SubscriptionInfo[size];
                }
            };

    private int mId = SubscriptionManager.INVALID_SUBSCRIPTION_ID;
    private String mIccId = "";
    private int mSimSlotIndex = SubscriptionManager.INVALID_SIM_SLOT_INDEX;
    private CharSequence mDisplayName = "";
    private CharSequence mCarrierName = "";
    private int mIconTint;
    private String mNumber = "";
    private int mDataRoaming = SubscriptionManager.DATA_ROAMING_DISABLE;
    private String mMcc;
    private String mMnc;
    private String mCountryIso = "";
    private boolean mEmbedded;
    private boolean mOpportunistic;
    private android.os.ParcelUuid mGroupUuid;
    private int mCarrierId = TelephonyManager.UNKNOWN_CARRIER_ID;
    private int mType = SubscriptionManager.SUBSCRIPTION_TYPE_LOCAL_SIM;
    private int mCardId = TelephonyManager.UNINITIALIZED_CARD_ID;
    private int mPortIndex = -1; // TelephonyManager.INVALID_PORT_INDEX
    private int mUsageSetting = SubscriptionManager.USAGE_SETTING_UNKNOWN;
    private boolean mOnlyNonTerrestrial;
    /** A bit per {@code SubscriptionManager.SERVICE_CAPABILITY_*}. */
    private int mServiceCapabilities;

    SubscriptionInfo() {
    }

    /** AOSP draws the subscription's icon tinted; no subscription here has an icon. */
    public android.graphics.Bitmap createIconBitmap(android.content.Context context) {
        return null;
    }

    public int describeContents() {
        return 0;
    }

    public int getCardId() {
        return mCardId;
    }

    public int getCarrierId() {
        return mCarrierId;
    }

    public CharSequence getCarrierName() {
        return mCarrierName;
    }

    public String getCountryIso() {
        return mCountryIso;
    }

    public int getDataRoaming() {
        return mDataRoaming;
    }

    public CharSequence getDisplayName() {
        return mDisplayName;
    }

    public android.os.ParcelUuid getGroupUuid() {
        return mGroupUuid;
    }

    public String getIccId() {
        return mIccId;
    }

    public int getIconTint() {
        return mIconTint;
    }

    /** AOSP: the MCC as a number, 0 when unknown. */
    @Deprecated public int getMcc() {
        try {
            return mMcc == null ? 0 : Integer.parseInt(mMcc);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    public String getMccString() {
        return mMcc;
    }

    @Deprecated public int getMnc() {
        try {
            return mMnc == null ? 0 : Integer.parseInt(mMnc);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    public String getMncString() {
        return mMnc;
    }

    @Deprecated public String getNumber() {
        return mNumber;
    }

    public int getPortIndex() {
        return mPortIndex;
    }

    public java.util.Set<java.lang.Integer> getServiceCapabilities() {
        java.util.Set<Integer> set = new java.util.HashSet<>();
        for (int bit = 0; bit < 31; bit++) {
            if ((mServiceCapabilities & (1 << bit)) != 0) {
                set.add(bit + 1);
            }
        }
        return java.util.Collections.unmodifiableSet(set);
    }

    public int getSimSlotIndex() {
        return mSimSlotIndex;
    }

    public int getSubscriptionId() {
        return mId;
    }

    public int getSubscriptionType() {
        return mType;
    }

    public int getUsageSetting() {
        return mUsageSetting;
    }

    public boolean isEmbedded() {
        return mEmbedded;
    }

    public boolean isOnlyNonTerrestrialNetwork() {
        return mOnlyNonTerrestrial;
    }

    public boolean isOpportunistic() {
        return mOpportunistic;
    }

    public void writeToParcel(android.os.Parcel dest, int flags) {
        dest.writeInt(mId);
        dest.writeString(mIccId);
        dest.writeInt(mSimSlotIndex);
        dest.writeCharSequence(mDisplayName);
        dest.writeCharSequence(mCarrierName);
        dest.writeInt(mIconTint);
        dest.writeString(mNumber);
        dest.writeInt(mDataRoaming);
        dest.writeString(mMcc);
        dest.writeString(mMnc);
        dest.writeString(mCountryIso);
        dest.writeBoolean(mEmbedded);
        dest.writeBoolean(mOpportunistic);
        dest.writeTypedObject(mGroupUuid, flags);
        dest.writeInt(mCarrierId);
        dest.writeInt(mType);
        dest.writeInt(mCardId);
        dest.writeInt(mPortIndex);
        dest.writeInt(mUsageSetting);
        dest.writeBoolean(mOnlyNonTerrestrial);
        dest.writeInt(mServiceCapabilities);
    }

    @Override
    public String toString() {
        return "[SubscriptionInfo: id=" + mId + " simSlotIndex=" + mSimSlotIndex
                + " displayName=" + mDisplayName + " carrierId=" + mCarrierId + "]";
    }
}
