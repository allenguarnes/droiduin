package android.view;

/**
 * Feedback for scroll events (AOSP gives haptics at scroll limits and on snaps). The desktop
 * has no haptic motor to drive for a mouse wheel or touchpad, so {@link #createProvider}
 * returns a provider that does nothing.
 */
public interface ScrollFeedbackProvider {
    public static android.view.ScrollFeedbackProvider createProvider(android.view.View view) {
        return NoFeedback.INSTANCE;
    }
    public void onScrollLimit(int inputDeviceId, int source, int axis, boolean isStart);
    public void onScrollProgress(int inputDeviceId, int source, int axis, int deltaInPixels);
    public void onSnapToItem(int inputDeviceId, int source, int axis);
}

/** The provider {@link ScrollFeedbackProvider#createProvider} returns: no feedback. */
final class NoFeedback implements ScrollFeedbackProvider {
    static final NoFeedback INSTANCE = new NoFeedback();

    @Override
    public void onScrollLimit(int inputDeviceId, int source, int axis, boolean isStart) {}

    @Override
    public void onScrollProgress(int inputDeviceId, int source, int axis, int deltaInPixels) {}

    @Override
    public void onSnapToItem(int inputDeviceId, int source, int axis) {}
}
