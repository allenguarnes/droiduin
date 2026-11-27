package android.graphics;

import droiduin.graphics.DisplayList;

/**
 * The canvas of a {@link RenderNode} recording or a window frame: a {@link Canvas} over a
 * {@link DisplayList} that reports hardware acceleration (the list replays through Skia, with
 * render nodes, like hwui's display lists). Render nodes drawn in a reorder section
 * ({@link #enableZ}) cast their shadows and draw sorted by Z at replay, as hwui's.
 */
public final class RecordingCanvas extends Canvas {
    /**
     * The render node recording into this canvas (hidden AOSP field, which edge effects
     * stretch); null for a window's own frame list.
     */
    @droiduin.Internal
    public RenderNode mNode;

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
