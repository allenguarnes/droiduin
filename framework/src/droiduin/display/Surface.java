package droiduin.display;

import droiduin.view.FrameSink;
import droiduin.view.ViewRoot;

/**
 * A native surface that a {@link ViewRoot} draws into: an Activity's {@link Window} or a
 * {@link SubWindow} (dialog, popup, toast). {@link Bridge} routes each surface's display
 * events here by id; input is surface-local. While the surface should keep the screen on
 * ({@link #keepScreenOn}, or a screen wake lock for the Activity window), it carries an idle
 * inhibitor, which the compositor honors while the surface is visible.
 */
abstract class Surface implements FrameSink {
    /** A press on this surface went to a touch-modal window above it; drop its gesture. */
    boolean blockedGesture;
    /** A frame of it is on screen (its first frame callback fired): it can have children. */
    boolean mapped;
    /** Its root keeps the screen on. */
    private boolean mKeepScreenOn;
    /** An idle inhibitor is on the native surface. */
    private boolean mInhibiting;

    @Override
    public final void keepScreenOn(boolean on) {
        mKeepScreenOn = on;
        updateIdleInhibit();
    }

    /** Whether the surface should keep the screen on. */
    boolean keepsScreenOn() {
        return mKeepScreenOn;
    }

    /** Adds or removes the native surface's idle inhibitor as {@link #keepsScreenOn} says. */
    final void updateIdleInhibit() {
        final int id = id();
        final boolean want = id >= 0 && keepsScreenOn();
        if (want != mInhibiting) {
            mInhibiting = want;
            if (id >= 0) {
                Bridge.idleInhibit(id, want);
            }
        }
    }

    /** The native surface's id; -1 while it has none. */
    abstract int id();

    /** New size (px) and density from the compositor. */
    abstract void onConfigure(int width, int height, float density);

    /** Where the compositor placed a popup, in px relative to its parent window. */
    void onPosition(int x, int y) {
    }

    /** Where the content starts in the surface, px: input is offset by it. */
    int insetLeft() {
        return 0;
    }

    int insetTop() {
        return 0;
    }

    /** The surface's frame callback fired. */
    abstract void onFrame();

    /** The user closed the window, or the compositor dismissed the popup. */
    abstract void onClose();

    /** Keyboard focus moved to or away from this surface. */
    abstract void onFocus(boolean focused);

    /** The root drawn into this surface; null until attached. */
    abstract ViewRoot root();

    /** This surface's input translator. */
    abstract Input input();

    /** What the surface is, for the touch trace: its kind and title. */
    abstract String describe();
}
