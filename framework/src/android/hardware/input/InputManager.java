package android.hardware.input;

/**
 * The {@code input} service: the input devices are the fixed ones of
 * {@link android.view.InputDevice} (the Wayland seat, id 0, and the virtual keyboard, -1).
 * They never change while the app runs, so device listeners are kept but never called.
 */
public final class InputManager {
    public static final String ACTION_QUERY_KEYBOARD_LAYOUTS = "android.hardware.input.action.QUERY_KEYBOARD_LAYOUTS";
    public static final String META_DATA_KEYBOARD_LAYOUTS = "android.hardware.input.metadata.KEYBOARD_LAYOUTS";

    private static final InputManager INSTANCE = new InputManager();

    private final java.util.concurrent.CopyOnWriteArrayList<InputDeviceListener> mListeners =
            new java.util.concurrent.CopyOnWriteArrayList<>();

    InputManager() {
    }

    /** The process's input service. */
    @droiduin.Internal
    public static InputManager get() {
        return INSTANCE;
    }

    public android.hardware.input.HostUsiVersion getHostUsiVersion(android.view.Display p0) {
        throw new droiduin.NotImplemented("android.hardware.input.InputManager#getHostUsiVersion(android.view.Display)");
    }
    public android.view.InputDevice getInputDevice(int p0) {
        return android.view.InputDevice.getDevice(p0);
    }
    public int[] getInputDeviceIds() {
        return android.view.InputDevice.getDeviceIds();
    }
    public android.view.InputDevice.ViewBehavior getInputDeviceViewBehavior(int p0) {
        throw new droiduin.NotImplemented("android.hardware.input.InputManager#getInputDeviceViewBehavior(int)");
    }
    /** AOSP's default ({@code config_maximumObscuringOpacityForTouch}). */
    public float getMaximumObscuringOpacityForTouch() {
        return 0.8f;
    }
    public boolean isStylusPointerIconEnabled() {
        return false;
    }
    public void registerInputDeviceListener(android.hardware.input.InputManager.InputDeviceListener p0, android.os.Handler p1) {
        if (p0 == null) {
            throw new IllegalArgumentException("listener must not be null");
        }
        mListeners.addIfAbsent(p0);
    }
    public void unregisterInputDeviceListener(android.hardware.input.InputManager.InputDeviceListener p0) {
        if (p0 == null) {
            throw new IllegalArgumentException("listener must not be null");
        }
        mListeners.remove(p0);
    }
    public android.view.VerifiedInputEvent verifyInputEvent(android.view.InputEvent p0) {
        throw new droiduin.NotImplemented("android.hardware.input.InputManager#verifyInputEvent(android.view.InputEvent)");
    }
    public static interface InputDeviceListener {
        public void onInputDeviceAdded(int p0);
        public void onInputDeviceChanged(int p0);
        public void onInputDeviceRemoved(int p0);
    }
}
