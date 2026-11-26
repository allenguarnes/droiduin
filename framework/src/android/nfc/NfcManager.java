package android.nfc;

/**
 * The manager behind {@code Context.NFC_SERVICE}, as AOSP's on a device without NFC hardware:
 * it exists, but it has no adapter.
 */

public final class NfcManager {
    private static final NfcManager INSTANCE = new NfcManager();

    NfcManager() {
    }

    /** The process's instance behind {@code Context.NFC_SERVICE}. */
    @droiduin.Internal
    public static NfcManager get() {
        return INSTANCE;
    }

    public android.nfc.NfcAdapter getDefaultAdapter() {
        return null;
    }
}
