package android.hardware.input;

/**
 * The {@code input} service: the input devices of {@link android.view.InputDevice} (the
 * Wayland seat, id 0, the virtual keyboard, -1, and the game controllers,
 * {@link droiduin.display.Gamepads}). Device listeners hear of game controllers plugged in or
 * out, on their handler's thread (without one, the registering thread's Looper, as AOSP's
 * {@code InputManagerGlobal}; the main one if it has none).
 */
public final class InputManager {
    public static final String ACTION_QUERY_KEYBOARD_LAYOUTS = "android.hardware.input.action.QUERY_KEYBOARD_LAYOUTS";
    public static final String META_DATA_KEYBOARD_LAYOUTS = "android.hardware.input.metadata.KEYBOARD_LAYOUTS";

    private static final InputManager INSTANCE = new InputManager();

    /** A listener and the Handler that calls it. */
    private record Delegate(InputDeviceListener listener, android.os.Handler handler) {
    }

    private final java.util.concurrent.CopyOnWriteArrayList<Delegate> mListeners =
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
        droiduin.display.Gamepads.start();
        android.os.Looper looper = p1 != null ? p1.getLooper() : android.os.Looper.myLooper();
        if (looper == null) {
            looper = android.os.Looper.getMainLooper();
        }
        synchronized (mListeners) {
            for (Delegate d : mListeners) {
                if (d.listener == p0) {
                    return;
                }
            }
            mListeners.add(new Delegate(p0, new android.os.Handler(looper)));
        }
    }
    public void unregisterInputDeviceListener(android.hardware.input.InputManager.InputDeviceListener p0) {
        if (p0 == null) {
            throw new IllegalArgumentException("listener must not be null");
        }
        synchronized (mListeners) {
            mListeners.removeIf(d -> d.listener == p0);
        }
    }

    /** A game controller, device {@code id}, was plugged in. */
    @droiduin.Internal
    public void deviceAdded(int id) {
        for (Delegate d : mListeners) {
            d.handler.post(() -> {
                if (mListeners.contains(d)) {
                    d.listener.onInputDeviceAdded(id);
                }
            });
        }
    }

    /** Game controller {@code id} was unplugged. */
    @droiduin.Internal
    public void deviceRemoved(int id) {
        for (Delegate d : mListeners) {
            d.handler.post(() -> {
                if (mListeners.contains(d)) {
                    d.listener.onInputDeviceRemoved(id);
                }
            });
        }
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
