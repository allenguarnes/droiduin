package android.view;

/** Common base of {@link KeyEvent} and {@link MotionEvent}. */
public abstract class InputEvent implements android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.view.InputEvent> CREATOR = null;
    InputEvent() {
    }

    public boolean isFromSource(int source) {
        return (getSource() & source) == source;
    }
    public int describeContents() {
        throw new droiduin.NotImplemented("android.view.InputEvent#describeContents()");
    }
    public final android.view.InputDevice getDevice() {
        return InputDevice.getDevice(getDeviceId());
    }
    public abstract int getDeviceId();
    public abstract long getEventTime();
    public abstract int getSource();
}
