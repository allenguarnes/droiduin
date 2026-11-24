package android.bluetooth;

/**
 * A remote device named by its address. The local adapter is always off, so as in AOSP with
 * Bluetooth off the device has no name, class, type or UUIDs, isn't bonded, and bonding,
 * GATT connections and sockets fail.
 */

public final class BluetoothDevice implements android.os.Parcelable {
    public static final String ACTION_ACL_CONNECTED = "android.bluetooth.device.action.ACL_CONNECTED";
    public static final String ACTION_ACL_DISCONNECTED = "android.bluetooth.device.action.ACL_DISCONNECTED";
    public static final String ACTION_ACL_DISCONNECT_REQUESTED = "android.bluetooth.device.action.ACL_DISCONNECT_REQUESTED";
    public static final String ACTION_ALIAS_CHANGED = "android.bluetooth.device.action.ALIAS_CHANGED";
    public static final String ACTION_BOND_STATE_CHANGED = "android.bluetooth.device.action.BOND_STATE_CHANGED";
    public static final String ACTION_CLASS_CHANGED = "android.bluetooth.device.action.CLASS_CHANGED";
    public static final String ACTION_ENCRYPTION_CHANGE = "android.bluetooth.device.action.ENCRYPTION_CHANGE";
    public static final String ACTION_FOUND = "android.bluetooth.device.action.FOUND";
    public static final String ACTION_KEY_MISSING = "android.bluetooth.device.action.KEY_MISSING";
    public static final String ACTION_NAME_CHANGED = "android.bluetooth.device.action.NAME_CHANGED";
    public static final String ACTION_PAIRING_REQUEST = "android.bluetooth.device.action.PAIRING_REQUEST";
    public static final String ACTION_UUID = "android.bluetooth.device.action.UUID";
    public static final int ADDRESS_TYPE_ANONYMOUS = 255;
    public static final int ADDRESS_TYPE_PUBLIC = 0;
    public static final int ADDRESS_TYPE_RANDOM = 1;
    public static final int ADDRESS_TYPE_UNKNOWN = 65535;
    public static final int BOND_BONDED = 12;
    public static final int BOND_BONDING = 11;
    public static final int BOND_NONE = 10;
    public static final android.os.Parcelable.Creator<android.bluetooth.BluetoothDevice> CREATOR =
            new android.os.Parcelable.Creator<>() {
                @Override
                public BluetoothDevice createFromParcel(android.os.Parcel in) {
                    return new BluetoothDevice(in.readString(), in.readInt());
                }

                @Override
                public BluetoothDevice[] newArray(int size) {
                    return new BluetoothDevice[size];
                }
            };
    public static final int DEVICE_TYPE_CLASSIC = 1;
    public static final int DEVICE_TYPE_DUAL = 3;
    public static final int DEVICE_TYPE_LE = 2;
    public static final int DEVICE_TYPE_UNKNOWN = 0;
    public static final int ENCRYPTION_ALGORITHM_AES = 2;
    public static final int ENCRYPTION_ALGORITHM_E0 = 1;
    public static final int ENCRYPTION_ALGORITHM_NONE = 0;
    public static final int ERROR = -2147483648;
    public static final String EXTRA_BOND_STATE = "android.bluetooth.device.extra.BOND_STATE";
    public static final String EXTRA_CLASS = "android.bluetooth.device.extra.CLASS";
    public static final String EXTRA_DEVICE = "android.bluetooth.device.extra.DEVICE";
    public static final String EXTRA_ENCRYPTION_ALGORITHM = "android.bluetooth.device.extra.EXTRA_ENCRYPTION_ALGORITHM";
    public static final String EXTRA_ENCRYPTION_ENABLED = "android.bluetooth.device.extra.ENCRYPTION_ENABLED";
    public static final String EXTRA_ENCRYPTION_STATUS = "android.bluetooth.device.extra.ENCRYPTION_STATUS";
    public static final String EXTRA_IS_COORDINATED_SET_MEMBER = "android.bluetooth.extra.IS_COORDINATED_SET_MEMBER";
    public static final String EXTRA_KEY_SIZE = "android.bluetooth.device.extra.KEY_SIZE";
    public static final String EXTRA_NAME = "android.bluetooth.device.extra.NAME";
    public static final String EXTRA_PAIRING_KEY = "android.bluetooth.device.extra.PAIRING_KEY";
    public static final String EXTRA_PAIRING_VARIANT = "android.bluetooth.device.extra.PAIRING_VARIANT";
    public static final String EXTRA_PREVIOUS_BOND_STATE = "android.bluetooth.device.extra.PREVIOUS_BOND_STATE";
    public static final String EXTRA_RSSI = "android.bluetooth.device.extra.RSSI";
    public static final String EXTRA_TRANSPORT = "android.bluetooth.device.extra.TRANSPORT";
    public static final String EXTRA_UUID = "android.bluetooth.device.extra.UUID";
    public static final int PAIRING_VARIANT_PASSKEY_CONFIRMATION = 2;
    public static final int PAIRING_VARIANT_PIN = 0;
    public static final int PHY_LE_1M = 1;
    public static final int PHY_LE_1M_MASK = 1;
    public static final int PHY_LE_2M = 2;
    public static final int PHY_LE_2M_MASK = 2;
    public static final int PHY_LE_CODED = 3;
    public static final int PHY_LE_CODED_MASK = 4;
    public static final int PHY_OPTION_NO_PREFERRED = 0;
    public static final int PHY_OPTION_S2 = 1;
    public static final int PHY_OPTION_S8 = 2;
    public static final int TRANSPORT_AUTO = 0;
    public static final int TRANSPORT_BREDR = 1;
    public static final int TRANSPORT_LE = 2;
    private final String mAddress;
    private final int mAddressType;

    /** AOSP's checks: a valid address of a known type, all zeros when anonymous. */
    BluetoothDevice(String address, int addressType) {
        if (!BluetoothAdapter.checkBluetoothAddress(address)) {
            throw new IllegalArgumentException(address + " is not a valid Bluetooth address");
        }
        if (addressType != ADDRESS_TYPE_PUBLIC && addressType != ADDRESS_TYPE_RANDOM
                && addressType != ADDRESS_TYPE_ANONYMOUS) {
            throw new IllegalArgumentException(addressType + " is not a Bluetooth address type");
        }
        if (addressType == ADDRESS_TYPE_ANONYMOUS && !"00:00:00:00:00:00".equals(address)) {
            throw new IllegalArgumentException("Invalid address for anonymous address type");
        }
        mAddress = address;
        mAddressType = addressType;
    }
    public android.bluetooth.BluetoothGatt connectGatt(android.content.Context p0, boolean p1, android.bluetooth.BluetoothGattCallback p2) {
        return null;
    }
    public android.bluetooth.BluetoothGatt connectGatt(android.content.Context p0, boolean p1, android.bluetooth.BluetoothGattCallback p2, int p3) {
        return null;
    }
    public android.bluetooth.BluetoothGatt connectGatt(android.content.Context p0, boolean p1, android.bluetooth.BluetoothGattCallback p2, int p3, int p4) {
        return null;
    }
    public android.bluetooth.BluetoothGatt connectGatt(android.content.Context p0, boolean p1, android.bluetooth.BluetoothGattCallback p2, int p3, int p4, android.os.Handler p5) {
        return null;
    }
    public boolean createBond() {
        return false;
    }
    public android.bluetooth.BluetoothSocket createInsecureL2capChannel(int p0) throws java.io.IOException {
        throw new java.io.IOException("Bluetooth is off");
    }
    public android.bluetooth.BluetoothSocket createInsecureRfcommSocketToServiceRecord(java.util.UUID p0) throws java.io.IOException {
        throw new java.io.IOException("Bluetooth is off");
    }
    public android.bluetooth.BluetoothSocket createL2capChannel(int p0) throws java.io.IOException {
        throw new java.io.IOException("Bluetooth is off");
    }
    public android.bluetooth.BluetoothSocket createRfcommSocketToServiceRecord(java.util.UUID p0) throws java.io.IOException {
        throw new java.io.IOException("Bluetooth is off");
    }
    public android.bluetooth.BluetoothSocket createUsingSocketSettings(android.bluetooth.BluetoothSocketSettings p0) throws java.io.IOException {
        throw new java.io.IOException("Bluetooth is off");
    }
    public int describeContents() {
        return 0;
    }
    public boolean fetchUuidsWithSdp() {
        return false;
    }
    public String getAddress() {
        return mAddress;
    }
    public int getAddressType() {
        return mAddressType;
    }
    public String getAlias() {
        return null;
    }
    public android.bluetooth.BluetoothClass getBluetoothClass() {
        return null;
    }
    public int getBondState() {
        return BOND_NONE;
    }
    public android.bluetooth.BluetoothDevice.BluetoothAddress getIdentityAddressWithType() {
        return new BluetoothAddress(null, ADDRESS_TYPE_UNKNOWN);
    }
    public String getName() {
        return null;
    }
    public int getType() {
        return DEVICE_TYPE_UNKNOWN;
    }
    public android.os.ParcelUuid[] getUuids() {
        return null;
    }
    public int setAlias(String p0) {
        if (p0 != null && p0.isEmpty()) {
            throw new IllegalArgumentException("alias cannot be the empty string");
        }
        return BluetoothStatusCodes.ERROR_BLUETOOTH_NOT_ENABLED;
    }
    public boolean setPairingConfirmation(boolean p0) {
        return false;
    }
    public boolean setPin(byte[] p0) {
        return false;
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        p0.writeString(mAddress);
        p0.writeInt(mAddressType);
    }
    public static final class BluetoothAddress implements android.os.Parcelable {
        public static final android.os.Parcelable.Creator<android.bluetooth.BluetoothDevice.BluetoothAddress> CREATOR =
                new android.os.Parcelable.Creator<>() {
                    @Override
                    public BluetoothAddress createFromParcel(android.os.Parcel in) {
                        return new BluetoothAddress(in.readString(), in.readInt());
                    }

                    @Override
                    public BluetoothAddress[] newArray(int size) {
                        return new BluetoothAddress[size];
                    }
                };
        private final String mAddress;
        private final int mAddressType;
        public BluetoothAddress(String p0, int p1) {
            mAddress = p0;
            mAddressType = p1;
        }
        public int describeContents() {
            return 0;
        }
        public String getAddress() {
            return mAddress;
        }
        public int getAddressType() {
            return mAddressType;
        }
        public void writeToParcel(android.os.Parcel p0, int p1) {
            p0.writeString(mAddress);
            p0.writeInt(mAddressType);
        }
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof BluetoothDevice d && mAddress.equals(d.mAddress);
    }

    @Override
    public int hashCode() {
        return mAddress.hashCode();
    }

    @Override
    public String toString() {
        return mAddress;
    }
}
