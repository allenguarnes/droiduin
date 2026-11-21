package droiduin.view;

import android.graphics.Canvas;

/**
 * Where a {@link ViewRoot} draws its frames. The display bridge implements it: each frame
 * the root asks for a canvas of the window size, draws the view tree into it, and hands it
 * back to be presented.
 */
public interface FrameSink {
    /** A canvas for a {@code width} x {@code height} px frame. */
    Canvas begin(int width, int height);

    /** Presents the frame drawn into {@code canvas}, the one {@link #begin} returned. */
    void end(Canvas canvas);
}
