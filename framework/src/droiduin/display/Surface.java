package droiduin.display;

import droiduin.view.FrameSink;
import droiduin.view.ViewRoot;

/**
 * A native surface that a {@link ViewRoot} draws into: an Activity's {@link Window} or a
 * {@link SubWindow} (dialog, popup, toast). {@link Bridge} routes each surface's display
 * events here by id; input is surface-local.
 */
abstract class Surface implements FrameSink {
    /** A press on this surface went to a touch-modal window above it; drop its gesture. */
    boolean blockedGesture;
    /** A frame of it is on screen (its first frame callback fired): it can have children. */
    boolean mapped;

    /** New size (px) and density from the compositor. */
    abstract void onConfigure(int width, int height, float density);

    /** Where the compositor placed a popup, in px relative to its parent window. */
    void onPosition(int x, int y) {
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
}
