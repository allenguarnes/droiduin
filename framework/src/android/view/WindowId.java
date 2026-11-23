package android.view;

/**
 * A window's identity (AOSP {@code WindowId}), from {@link View#getWindowId}: one instance
 * per attached window, so the views of one window share it and compare equal. It tells
 * whether the window has focus and reports focus changes to its observers. Window ids stay in
 * the app's process: they are not parcelable.
 */
public class WindowId implements android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.view.WindowId> CREATOR = null;

    private final droiduin.view.AttachInfo mAttachInfo;
    private final java.util.ArrayList<FocusObserver> mObservers = new java.util.ArrayList<>();

    WindowId(droiduin.view.AttachInfo attachInfo) {
        mAttachInfo = attachInfo;
    }

    /** The window's id; made once per window. */
    static WindowId of(droiduin.view.AttachInfo attachInfo) {
        if (attachInfo.windowId == null) {
            attachInfo.windowId = new WindowId(attachInfo);
        }
        return attachInfo.windowId;
    }

    /** Called by the window when it gains or loses focus. */
    @droiduin.Internal
    public void dispatchFocusChanged(boolean hasFocus) {
        for (FocusObserver o : new java.util.ArrayList<>(mObservers)) {
            if (hasFocus) {
                o.onFocusGained(this);
            } else {
                o.onFocusLost(this);
            }
        }
    }

    public int describeContents() {
        return 0;
    }
    public boolean isFocused() {
        return mAttachInfo.hasWindowFocus;
    }
    public void registerFocusObserver(android.view.WindowId.FocusObserver p0) {
        if (!mObservers.contains(p0)) {
            mObservers.add(p0);
        }
    }
    public void unregisterFocusObserver(android.view.WindowId.FocusObserver p0) {
        mObservers.remove(p0);
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        throw new droiduin.NotImplemented("android.view.WindowId#writeToParcel(android.os.Parcel,int)");
    }
    public abstract static class FocusObserver {
        public FocusObserver() {
        }
        public abstract void onFocusGained(android.view.WindowId p0);
        public abstract void onFocusLost(android.view.WindowId p0);
    }
}
