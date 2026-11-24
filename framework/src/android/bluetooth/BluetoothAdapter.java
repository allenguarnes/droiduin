package android.bluetooth;

/**
 * The local adapter: present and always off, since the host has no Bluetooth stack yet. It
 * answers as AOSP's adapter does in {@link #STATE_OFF}: enabling, discovery and naming fail,
 * nothing is bonded or connected, no LE scanner or advertiser exists, sockets don't open and
 * profile proxies aren't given. Requests to turn it on ({@link #ACTION_REQUEST_ENABLE}) are
 * declined as a user would. The address is the one Android gives apps without
 * {@code LOCAL_MAC_ADDRESS}; remote devices can be named by address but never reached.
 */

public final class BluetoothAdapter {
    public static final String ACTION_CONNECTION_STATE_CHANGED = "android.bluetooth.adapter.action.CONNECTION_STATE_CHANGED";
    public static final String ACTION_DISCOVERY_FINISHED = "android.bluetooth.adapter.action.DISCOVERY_FINISHED";
    public static final String ACTION_DISCOVERY_STARTED = "android.bluetooth.adapter.action.DISCOVERY_STARTED";
    public static final String ACTION_LOCAL_NAME_CHANGED = "android.bluetooth.adapter.action.LOCAL_NAME_CHANGED";
    public static final String ACTION_REQUEST_DISCOVERABLE = "android.bluetooth.adapter.action.REQUEST_DISCOVERABLE";
    public static final String ACTION_REQUEST_ENABLE = "android.bluetooth.adapter.action.REQUEST_ENABLE";
    public static final String ACTION_SCAN_MODE_CHANGED = "android.bluetooth.adapter.action.SCAN_MODE_CHANGED";
    public static final String ACTION_STATE_CHANGED = "android.bluetooth.adapter.action.STATE_CHANGED";
    public static final int ERROR = -2147483648;
    public static final String EXTRA_CONNECTION_STATE = "android.bluetooth.adapter.extra.CONNECTION_STATE";
    public static final String EXTRA_DISCOVERABLE_DURATION = "android.bluetooth.adapter.extra.DISCOVERABLE_DURATION";
    public static final String EXTRA_LOCAL_NAME = "android.bluetooth.adapter.extra.LOCAL_NAME";
    public static final String EXTRA_PREVIOUS_CONNECTION_STATE = "android.bluetooth.adapter.extra.PREVIOUS_CONNECTION_STATE";
    public static final String EXTRA_PREVIOUS_SCAN_MODE = "android.bluetooth.adapter.extra.PREVIOUS_SCAN_MODE";
    public static final String EXTRA_PREVIOUS_STATE = "android.bluetooth.adapter.extra.PREVIOUS_STATE";
    public static final String EXTRA_SCAN_MODE = "android.bluetooth.adapter.extra.SCAN_MODE";
    public static final String EXTRA_STATE = "android.bluetooth.adapter.extra.STATE";
    public static final int SCAN_MODE_CONNECTABLE = 21;
    public static final int SCAN_MODE_CONNECTABLE_DISCOVERABLE = 23;
    public static final int SCAN_MODE_NONE = 20;
    public static final int STATE_CONNECTED = 2;
    public static final int STATE_CONNECTING = 1;
    public static final int STATE_DISCONNECTED = 0;
    public static final int STATE_DISCONNECTING = 3;
    public static final int STATE_OFF = 10;
    public static final int STATE_ON = 12;
    public static final int STATE_TURNING_OFF = 13;
    public static final int STATE_TURNING_ON = 11;
    BluetoothAdapter() {
    }
    public boolean cancelDiscovery() {
        return false;
    }
    public static boolean checkBluetoothAddress(String p0) {
        if (p0 == null || p0.length() != 17) {
            return false;
        }
        for (int i = 0; i < 17; i++) {
            char c = p0.charAt(i);
            boolean ok = i % 3 == 2 ? c == ':' : (c >= '0' && c <= '9') || (c >= 'A' && c <= 'F');
            if (!ok) {
                return false;
            }
        }
        return true;
    }
    public void closeProfileProxy(int p0, android.bluetooth.BluetoothProfile p1) {
        // No proxy is ever handed out.
    }
    @Deprecated public boolean disable() {
        return false;
    }
    @Deprecated public boolean enable() {
        return false;
    }
    public String getAddress() {
        return DEFAULT_MAC_ADDRESS;
    }
    public android.bluetooth.le.BluetoothLeAdvertiser getBluetoothLeAdvertiser() {
        return null;
    }
    public android.bluetooth.le.BluetoothLeScanner getBluetoothLeScanner() {
        return null;
    }
    public java.util.Set<android.bluetooth.BluetoothDevice> getBondedDevices() {
        return new java.util.HashSet<>();
    }
    @Deprecated public static android.bluetooth.BluetoothAdapter getDefaultAdapter() {
        return INSTANCE;
    }
    public java.time.Duration getDiscoverableTimeout() {
        return null;
    }
    public int getLeMaximumAdvertisingDataLength() {
        return 0;
    }
    public int getMaxConnectedAudioDevices() {
        throw new droiduin.NotImplemented("android.bluetooth.BluetoothAdapter#getMaxConnectedAudioDevices()");
    }
    public String getName() {
        return android.os.Build.MODEL;
    }
    public int getProfileConnectionState(int p0) {
        return STATE_DISCONNECTED;
    }
    public boolean getProfileProxy(android.content.Context p0, android.bluetooth.BluetoothProfile.ServiceListener p1, int p2) {
        return false;
    }
    public android.bluetooth.BluetoothDevice getRemoteDevice(String p0) {
        return new BluetoothDevice(p0, BluetoothDevice.ADDRESS_TYPE_PUBLIC);
    }
    public android.bluetooth.BluetoothDevice getRemoteDevice(byte[] p0) {
        if (p0 == null || p0.length != 6) {
            throw new IllegalArgumentException("Bluetooth address must have 6 bytes");
        }
        return new BluetoothDevice(String.format(java.util.Locale.ROOT,
                "%02X:%02X:%02X:%02X:%02X:%02X", p0[0], p0[1], p0[2], p0[3], p0[4], p0[5]),
                BluetoothDevice.ADDRESS_TYPE_PUBLIC);
    }
    public android.bluetooth.BluetoothDevice getRemoteLeDevice(String p0, int p1) {
        if (p1 != BluetoothDevice.ADDRESS_TYPE_PUBLIC && p1 != BluetoothDevice.ADDRESS_TYPE_RANDOM) {
            throw new IllegalArgumentException(p1 + " is not a Bluetooth address type");
        }
        return new BluetoothDevice(p0, p1);
    }
    public int getScanMode() {
        return SCAN_MODE_NONE;
    }
    public int getState() {
        return STATE_OFF;
    }
    public boolean isDiscovering() {
        return false;
    }
    public boolean isEnabled() {
        return false;
    }
    public boolean isLe2MPhySupported() {
        return false;
    }
    public int isLeAudioBroadcastAssistantSupported() {
        return BluetoothStatusCodes.ERROR_BLUETOOTH_NOT_ENABLED;
    }
    public int isLeAudioBroadcastSourceSupported() {
        return BluetoothStatusCodes.ERROR_BLUETOOTH_NOT_ENABLED;
    }
    public int isLeAudioSupported() {
        return BluetoothStatusCodes.ERROR_BLUETOOTH_NOT_ENABLED;
    }
    public boolean isLeCodedPhySupported() {
        return false;
    }
    public boolean isLeExtendedAdvertisingSupported() {
        return false;
    }
    public boolean isLePeriodicAdvertisingSupported() {
        return false;
    }
    public boolean isMultipleAdvertisementSupported() {
        return false;
    }
    public boolean isOffloadedFilteringSupported() {
        return false;
    }
    public boolean isOffloadedScanBatchingSupported() {
        return false;
    }
    public android.bluetooth.BluetoothServerSocket listenUsingInsecureL2capChannel() throws java.io.IOException {
        throw new java.io.IOException("Bluetooth is off");
    }
    public android.bluetooth.BluetoothServerSocket listenUsingInsecureRfcommWithServiceRecord(String p0, java.util.UUID p1) throws java.io.IOException {
        throw new java.io.IOException("Bluetooth is off");
    }
    public android.bluetooth.BluetoothServerSocket listenUsingL2capChannel() throws java.io.IOException {
        throw new java.io.IOException("Bluetooth is off");
    }
    public android.bluetooth.BluetoothServerSocket listenUsingRfcommWithServiceRecord(String p0, java.util.UUID p1) throws java.io.IOException {
        throw new java.io.IOException("Bluetooth is off");
    }
    public android.bluetooth.BluetoothServerSocket listenUsingSocketSettings(android.bluetooth.BluetoothSocketSettings p0) throws java.io.IOException {
        throw new java.io.IOException("Bluetooth is off");
    }
    public boolean setName(String p0) {
        return false;
    }
    public boolean startDiscovery() {
        return false;
    }
    @Deprecated public boolean startLeScan(android.bluetooth.BluetoothAdapter.LeScanCallback p0) {
        return false;
    }
    @Deprecated public boolean startLeScan(java.util.UUID[] p0, android.bluetooth.BluetoothAdapter.LeScanCallback p1) {
        return false;
    }
    @Deprecated public void stopLeScan(android.bluetooth.BluetoothAdapter.LeScanCallback p0) {
        // No scan ever starts.
    }
    public static interface LeScanCallback {
        public void onLeScan(android.bluetooth.BluetoothDevice p0, int p1, byte[] p2);
    }

    private static final BluetoothAdapter INSTANCE = new BluetoothAdapter();

    /** AOSP {@code BluetoothAdapter.DEFAULT_MAC_ADDRESS}. */
    private static final String DEFAULT_MAC_ADDRESS = "02:00:00:00:00:00";
}
