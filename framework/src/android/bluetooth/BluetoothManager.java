package android.bluetooth;

/**
 * The {@code bluetooth} service. There is no Bluetooth stack on the host yet: the adapter is
 * present and always off (see {@link BluetoothAdapter}), so nothing is connected and no GATT
 * server opens, as on a device whose Bluetooth is off.
 */

public final class BluetoothManager {
    BluetoothManager() {
    }
    public android.bluetooth.BluetoothAdapter getAdapter() {
        return BluetoothAdapter.getDefaultAdapter();
    }
    public java.util.List<android.bluetooth.BluetoothDevice> getConnectedDevices(int p0) {
        checkGatt(p0);
        return new java.util.ArrayList<>();
    }
    public int getConnectionState(android.bluetooth.BluetoothDevice p0, int p1) {
        checkGatt(p1);
        return BluetoothProfile.STATE_DISCONNECTED;
    }
    public java.util.List<android.bluetooth.BluetoothDevice> getDevicesMatchingConnectionStates(int p0, int[] p1) {
        checkGatt(p0);
        return new java.util.ArrayList<>();
    }
    public android.bluetooth.BluetoothGattServer openGattServer(android.content.Context p0, android.bluetooth.BluetoothGattServerCallback p1) {
        return null;
    }

    private static final BluetoothManager INSTANCE = new BluetoothManager();

    /** The process-wide manager. */
    @droiduin.Internal
    public static BluetoothManager get() {
        return INSTANCE;
    }

    /** AOSP accepts only the GATT profiles here. */
    private static void checkGatt(int profile) {
        if (profile != BluetoothProfile.GATT && profile != BluetoothProfile.GATT_SERVER) {
            throw new IllegalArgumentException("Profile not supported: " + profile);
        }
    }
}
