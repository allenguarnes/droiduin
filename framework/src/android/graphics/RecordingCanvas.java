package android.graphics;

import droiduin.graphics.DisplayList;

/**
 * The canvas of a {@link RenderNode} recording: a {@link Canvas} over the node's
 * {@link DisplayList} that reports hardware acceleration. Z reordering ({@link #enableZ}) is not
 * done; children draw in recording order.
 */
public final class RecordingCanvas extends Canvas {
    RecordingCanvas(DisplayList list) {
        super(list);
    }

    @Override
    public boolean isHardwareAccelerated() {
        return true;
    }

    @Override
    public void enableZ() {}

    @Override
    public void disableZ() {}
}
