package android.view.contentcapture;

/** Writes data a content capture service asked to share. */
public interface DataShareWriteAdapter {
    /** Sharing failed; nothing to do by default, as in AOSP. */
    public default void onError(int errorCode) {
    }
    public void onRejected();
    public void onWrite(android.os.ParcelFileDescriptor destination);
}
