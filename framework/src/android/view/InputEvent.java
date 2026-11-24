package android.view;

/** Common base of {@link KeyEvent} and {@link MotionEvent}. */
public abstract class InputEvent implements android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.view.InputEvent> CREATOR =
            new android.os.Parcelable.Creator<InputEvent>() {
        @Override
        public InputEvent createFromParcel(android.os.Parcel in) {
            final int token = in.readInt();
            if (token == KeyEvent.PARCEL_TOKEN_KEY_EVENT) {
                return KeyEvent.createFromParcelBody(in);
            } else if (token == MotionEvent.PARCEL_TOKEN_MOTION_EVENT) {
                return MotionEvent.createFromParcelBody(in);
            }
            throw new IllegalStateException("Unexpected input event type token in parcel.");
        }

        @Override
        public InputEvent[] newArray(int size) {
            return new InputEvent[size];
        }
    };
    InputEvent() {
    }

    public boolean isFromSource(int source) {
        return (getSource() & source) == source;
    }
    public int describeContents() {
        return 0;
    }
    public final android.view.InputDevice getDevice() {
        return InputDevice.getDevice(getDeviceId());
    }
    public abstract int getDeviceId();
    public abstract long getEventTime();
    public abstract int getSource();
}
