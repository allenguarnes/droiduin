package android.graphics;

import droiduin.graphics.DisplayList;

/**
 * The canvas of a {@link RenderNode} recording or a window frame: a {@link Canvas} over a
 * {@link DisplayList} that reports hardware acceleration (the list replays through Skia, with
 * render nodes, like hwui's display lists). Z reordering ({@link #enableZ}) is not done;
 * children draw in recording order, nodes in a reorder section with their shadows.
 */
public final class RecordingCanvas extends Canvas {
    RecordingCanvas(DisplayList list) {
        super(list);
    }

    /** The canvas of a window frame's list ({@link DisplayList#forWindow}). */
    @droiduin.Internal
    public static RecordingCanvas create(DisplayList list) {
        return new RecordingCanvas(list);
    }

    @Override
    public boolean isHardwareAccelerated() {
        return true;
    }
}
