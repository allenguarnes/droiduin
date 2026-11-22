package android.graphics;

/**
 * A recording of drawing commands: a {@link RenderNode} recording through a plain (software)
 * canvas, replayed into a target canvas as a node reference, so drawing a picture copies no
 * ops and the target's replay draws the node's list.
 */
public class Picture {
    private final RenderNode mNode = new RenderNode("Picture", Canvas::new);
    private Canvas mRecording;
    private int mWidth;
    private int mHeight;

    public Picture() {
        mNode.setClipToBounds(false);
    }

    public Picture(android.graphics.Picture p0) {
        throw new droiduin.NotImplemented("android.graphics.Picture#<init>(android.graphics.Picture)");
    }

    public android.graphics.Canvas beginRecording(int width, int height) {
        if (mRecording != null) {
            throw new IllegalStateException("Picture already recording, must call #endRecording()");
        }
        mWidth = width;
        mHeight = height;
        mNode.setPosition(0, 0, width, height);
        mRecording = mNode.startRecording(width, height);
        return mRecording;
    }

    /** Ends a recording in progress first, as AOSP does. */
    public void draw(android.graphics.Canvas canvas) {
        if (mRecording != null) {
            endRecording();
        }
        if (mNode.hasDisplayList()) {
            canvas.drawRenderNode(mNode);
        }
    }

    public void endRecording() {
        if (mRecording != null) {
            mRecording = null;
            mNode.endRecording();
        }
    }

    public int getHeight() {
        return mHeight;
    }

    public int getWidth() {
        return mWidth;
    }

    /** Recordings replay through Skia on either target, so nothing needs a GPU canvas. */
    public boolean requiresHardwareAcceleration() {
        return false;
    }
}
