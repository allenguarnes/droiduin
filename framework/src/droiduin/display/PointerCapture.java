package droiduin.display;

import droiduin.view.ViewRoot;

/**
 * Pointer capture (Rust {@code display/capture.rs}): a window's request for the pointer
 * locked on it with raw relative motion, AOSP {@code ViewRootImpl.requestPointerCapture}.
 * Granted or lost later, through {@link ViewRoot#pointerCaptureChanged}; a display without
 * pointer constraints and relative pointer refuses it. Main thread only.
 */
public final class PointerCapture {
    private PointerCapture() {}

    /** Asks for capture for {@code root}'s window ({@code on}) or releases it. */
    public static void request(ViewRoot root, boolean on) {
        final int window = Bridge.windowIdOf(root);
        if (window >= 0) {
            Bridge.setPointerCapture(window, on);
        }
    }
}
