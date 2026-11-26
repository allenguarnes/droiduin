package android.nfc;

/**
 * NFC, as on an Android device without NFC hardware: there is no adapter, so
 * {@link #getDefaultAdapter} returns null (AOSP finds no NFC service). The instance members
 * stay unimplemented, since no instance is ever made.
 */

public final class NfcAdapter {
    public static final String ACTION_ADAPTER_STATE_CHANGED = "android.nfc.action.ADAPTER_STATE_CHANGED";
    public static final String ACTION_CHANGE_TAG_INTENT_PREFERENCE = "android.nfc.action.CHANGE_TAG_INTENT_PREFERENCE";
    public static final String ACTION_NDEF_DISCOVERED = "android.nfc.action.NDEF_DISCOVERED";
    public static final String ACTION_PREFERRED_PAYMENT_CHANGED = "android.nfc.action.PREFERRED_PAYMENT_CHANGED";
    public static final String ACTION_TAG_DISCOVERED = "android.nfc.action.TAG_DISCOVERED";
    public static final String ACTION_TECH_DISCOVERED = "android.nfc.action.TECH_DISCOVERED";
    public static final String ACTION_TRANSACTION_DETECTED = "android.nfc.action.TRANSACTION_DETECTED";
    public static final String EXTRA_ADAPTER_STATE = "android.nfc.extra.ADAPTER_STATE";
    public static final String EXTRA_AID = "android.nfc.extra.AID";
    public static final String EXTRA_DATA = "android.nfc.extra.DATA";
    public static final String EXTRA_ID = "android.nfc.extra.ID";
    public static final String EXTRA_NDEF_MESSAGES = "android.nfc.extra.NDEF_MESSAGES";
    public static final String EXTRA_PREFERRED_PAYMENT_CHANGED_REASON = "android.nfc.extra.PREFERRED_PAYMENT_CHANGED_REASON";
    public static final String EXTRA_READER_PRESENCE_CHECK_DELAY = "presence";
    public static final String EXTRA_SECURE_ELEMENT_NAME = "android.nfc.extra.SECURE_ELEMENT_NAME";
    public static final String EXTRA_TAG = "android.nfc.extra.TAG";
    public static final int FLAG_LISTEN_DISABLE = 0;
    public static final int FLAG_LISTEN_KEEP = -2147483648;
    public static final int FLAG_LISTEN_NFC_PASSIVE_A = 1;
    public static final int FLAG_LISTEN_NFC_PASSIVE_B = 2;
    public static final int FLAG_LISTEN_NFC_PASSIVE_F = 4;
    public static final int FLAG_READER_DISABLE = 0;
    public static final int FLAG_READER_KEEP = -2147483648;
    public static final int FLAG_READER_NFC_A = 1;
    public static final int FLAG_READER_NFC_B = 2;
    public static final int FLAG_READER_NFC_BARCODE = 16;
    public static final int FLAG_READER_NFC_F = 4;
    public static final int FLAG_READER_NFC_V = 8;
    public static final int FLAG_READER_NO_PLATFORM_SOUNDS = 256;
    public static final int FLAG_READER_SKIP_NDEF_CHECK = 128;
    public static final int PREFERRED_PAYMENT_CHANGED = 2;
    public static final int PREFERRED_PAYMENT_LOADED = 1;
    public static final int PREFERRED_PAYMENT_UPDATED = 3;
    public static final int STATE_OFF = 1;
    public static final int STATE_ON = 3;
    public static final int STATE_TURNING_OFF = 4;
    public static final int STATE_TURNING_ON = 2;
    NfcAdapter() {
    }
    public boolean disable() {
        throw new droiduin.NotImplemented("android.nfc.NfcAdapter#disable()");
    }
    public void disableForegroundDispatch(android.app.Activity p0) {
        throw new droiduin.NotImplemented("android.nfc.NfcAdapter#disableForegroundDispatch(android.app.Activity)");
    }
    public void disableReaderMode(android.app.Activity p0) {
        throw new droiduin.NotImplemented("android.nfc.NfcAdapter#disableReaderMode(android.app.Activity)");
    }
    public boolean enable() {
        throw new droiduin.NotImplemented("android.nfc.NfcAdapter#enable()");
    }
    public void enableForegroundDispatch(android.app.Activity p0, android.app.PendingIntent p1, android.content.IntentFilter[] p2, String[][] p3) {
        throw new droiduin.NotImplemented("android.nfc.NfcAdapter#enableForegroundDispatch(android.app.Activity,android.app.PendingIntent,android.content.IntentFilter[],java.lang.String[][])");
    }
    public void enableReaderMode(android.app.Activity p0, android.nfc.NfcAdapter.ReaderCallback p1, int p2, android.os.Bundle p3) {
        throw new droiduin.NotImplemented("android.nfc.NfcAdapter#enableReaderMode(android.app.Activity,android.nfc.NfcAdapter.ReaderCallback,int,android.os.Bundle)");
    }
    public static android.nfc.NfcAdapter getDefaultAdapter(android.content.Context p0) {
        if (p0 == null) {
            throw new IllegalArgumentException("context cannot be null");
        }
        if (p0.getApplicationContext() == null) {
            throw new IllegalArgumentException(
                    "context not associated with any application (using a mock context?)");
        }
        return null;
    }
    public android.nfc.NfcAntennaInfo getNfcAntennaInfo() {
        throw new droiduin.NotImplemented("android.nfc.NfcAdapter#getNfcAntennaInfo()");
    }
    public android.nfc.WlcListenerDeviceInfo getWlcListenerDeviceInfo() {
        throw new droiduin.NotImplemented("android.nfc.NfcAdapter#getWlcListenerDeviceInfo()");
    }
    public boolean ignore(android.nfc.Tag p0, int p1, android.nfc.NfcAdapter.OnTagRemovedListener p2, android.os.Handler p3) {
        throw new droiduin.NotImplemented("android.nfc.NfcAdapter#ignore(android.nfc.Tag,int,android.nfc.NfcAdapter.OnTagRemovedListener,android.os.Handler)");
    }
    public boolean isEnabled() {
        throw new droiduin.NotImplemented("android.nfc.NfcAdapter#isEnabled()");
    }
    public boolean isObserveModeEnabled() {
        throw new droiduin.NotImplemented("android.nfc.NfcAdapter#isObserveModeEnabled()");
    }
    public boolean isObserveModeSupported() {
        throw new droiduin.NotImplemented("android.nfc.NfcAdapter#isObserveModeSupported()");
    }
    public boolean isReaderOptionEnabled() {
        throw new droiduin.NotImplemented("android.nfc.NfcAdapter#isReaderOptionEnabled()");
    }
    public boolean isReaderOptionSupported() {
        throw new droiduin.NotImplemented("android.nfc.NfcAdapter#isReaderOptionSupported()");
    }
    public boolean isSecureNfcEnabled() {
        throw new droiduin.NotImplemented("android.nfc.NfcAdapter#isSecureNfcEnabled()");
    }
    public boolean isSecureNfcSupported() {
        throw new droiduin.NotImplemented("android.nfc.NfcAdapter#isSecureNfcSupported()");
    }
    public boolean isTagIntentAllowed() {
        throw new droiduin.NotImplemented("android.nfc.NfcAdapter#isTagIntentAllowed()");
    }
    public boolean isTagIntentAppPreferenceSupported() {
        throw new droiduin.NotImplemented("android.nfc.NfcAdapter#isTagIntentAppPreferenceSupported()");
    }
    public boolean isWlcEnabled() {
        throw new droiduin.NotImplemented("android.nfc.NfcAdapter#isWlcEnabled()");
    }
    public void resetDiscoveryTechnology(android.app.Activity p0) {
        throw new droiduin.NotImplemented("android.nfc.NfcAdapter#resetDiscoveryTechnology(android.app.Activity)");
    }
    public void setDiscoveryTechnology(android.app.Activity p0, int p1, int p2) {
        throw new droiduin.NotImplemented("android.nfc.NfcAdapter#setDiscoveryTechnology(android.app.Activity,int,int)");
    }
    public boolean setObserveModeEnabled(boolean p0) {
        throw new droiduin.NotImplemented("android.nfc.NfcAdapter#setObserveModeEnabled(boolean)");
    }
    @Deprecated public static interface CreateBeamUrisCallback {
        @Deprecated public android.net.Uri[] createBeamUris(android.nfc.NfcEvent p0);
    }
    @Deprecated public static interface CreateNdefMessageCallback {
        @Deprecated public android.nfc.NdefMessage createNdefMessage(android.nfc.NfcEvent p0);
    }
    @Deprecated public static interface OnNdefPushCompleteCallback {
        @Deprecated public void onNdefPushComplete(android.nfc.NfcEvent p0);
    }
    public static interface OnTagRemovedListener {
        public void onTagRemoved();
    }
    public static interface ReaderCallback {
        public void onTagDiscovered(android.nfc.Tag p0);
    }
}
