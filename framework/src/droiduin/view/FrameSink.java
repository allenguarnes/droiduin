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

    /**
     * The size, in px, a sub-window's content measured to (its window attributes asked for
     * {@code WRAP_CONTENT} or a fixed size): the sink sizes its surface to match. Activity
     * windows are sized by the compositor and never get this.
     */
    default void contentSize(int width, int height) {
    }

    /**
     * The window asks to keep the screen on ({@code FLAG_KEEP_SCREEN_ON}, or a visible view
     * with {@link android.view.View#setKeepScreenOn}), or no longer does; also {@code false}
     * when the root stops drawing into this sink.
     */
    default void keepScreenOn(boolean on) {
    }

    /**
     * Whether frames are opaque: {@code opaque} frames start from opaque black instead of
     * transparent. {@code holes}: a SurfaceView below the window shows through a transparent
     * hole in it, so what is behind the window is still drawn. Told before every frame;
     * Activity windows only.
     */
    default void setOpaque(boolean opaque, boolean holes) {
    }
}
