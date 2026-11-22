package android.view;

import android.graphics.Canvas;
import droiduin.Internal;
import droiduin.graphics.DisplayList;

/**
 * The recording canvas of the hidden pre-API-29 {@link RenderNode} (androidx/Compose
 * {@code RenderNodeApi23}); not public API. Records like {@link android.graphics.RecordingCanvas}.
 */
@Internal
public final class DisplayListCanvas extends Canvas {
    DisplayListCanvas(DisplayList list) {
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

    public void drawRenderNode(RenderNode renderNode) {
        drawRenderNode(renderNode.mNode);
    }
}
