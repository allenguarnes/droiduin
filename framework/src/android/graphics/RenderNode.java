package android.graphics;

import droiduin.Internal;
import droiduin.graphics.DisplayList;
import droiduin.graphics.NodeSync;
import droiduin.graphics.Op;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;

/**
 * A display list of its own plus the properties applied when another list draws it
 * ({@link Canvas#drawRenderNode}). A parent records only a reference: the node's current
 * recording and properties are read when the frame holding the parent is handed to the
 * renderer, so re-recording the node or changing a property changes every list that draws it
 * without re-recording them.
 *
 * <p>At hand-off the properties become a short op prologue (translation to the node's position,
 * its transform, clips, an alpha layer) replayed before the node's ops; see
 * {@link droiduin.graphics.Frame}. Native replay keeps each node's recording and prologue between
 * frames, as hwui's render thread keeps its render nodes: a frame sends only the nodes whose
 * recording or properties changed since the last one ({@link NodeSync}). Elevation shadows are drawn when a reorder section
 * ({@link Canvas#enableZ}) draws the node, as hwui's: under the node's transform, on its Z
 * plane (tilted by X and Y rotations), its outline cut to the clip rect. A node projecting
 * backwards ({@link #setProjectBackwards}) draws onto the nearest ancestor list that draws a
 * projection receiver, right after that receiver, clipped to that list's node's outline
 * ({@code replay/nodes.rs}). Render effects draw the node through a layer. A
 * compositing layer ({@link #setUseCompositingLayer}, and a view's layer) is kept between
 * frames as hwui's: replay re-renders it only when the node's content changes, and property
 * changes (transform, alpha, the layer paint) composite the kept image again.
 */
public final class RenderNode {
    private static final AtomicLong sIds = new AtomicLong();
    /** Builds round-rect outline paths for shadows, under {@link DisplayList#HANDLE_LOCK}. */
    private static final Path sOutlinePath = new Path();
    /** The clip rect as a path, and the shadow outline cut to it; same lock. */
    private static final Path sClipPath = new Path();
    private static final Path sShadowPath = new Path();
    private static final RectF sBounds = new RectF();

    /** {@code PROJECTION} flags ({@link Op}). */
    private static final int PROJECT_BACKWARDS = 1;
    private static final int PROJECTION_RECEIVER = 2;
    private static final int PROJECTION_OUTLINE = 4;

    private final long mId = sIds.incrementAndGet();
    private final Function<DisplayList, Canvas> mCanvasFactory;
    private DisplayList mList;
    private Canvas mRecordingCanvas;
    private boolean mValid;

    private int mLeft, mTop, mRight, mBottom;
    private float mTranslationX, mTranslationY, mTranslationZ;
    private float mScaleX = 1, mScaleY = 1;
    private float mRotationX, mRotationY, mRotationZ;
    private float mPivotX, mPivotY;
    private boolean mPivotSet;
    private float mCameraDistance = 8;
    private float mAlpha = 1;
    private float mElevation;
    private boolean mClipToBounds = true;
    private boolean mHasClipRect;
    private final Rect mClipRect = new Rect();
    private boolean mClipToOutline;
    /** Copy of the outline, or null for none. */
    private Outline mOutline;
    private boolean mOverlapping = true;
    private boolean mCompositingLayer;
    private Paint mLayerPaint;
    private boolean mSoftwareLayer;
    private RenderEffect mRenderEffect;
    /** The overscroll stretch the node's edge effects asked for while it recorded, or null. */
    private StretchEffect mStretch;
    private int mAmbientShadowColor = 0xFF000000;
    private int mSpotShadowColor = 0xFF000000;
    private boolean mForceDarkAllowed = true;
    private boolean mProjectBackwards;
    private boolean mProjectionReceiver;
    /**
     * The recording draws a projection receiver (as of its end; nodes are receivers from when
     * they are made, a view's background node).
     */
    private boolean mDrawsReceiver;

    /**
     * The prologue last written ({@link #writeProperties}), reused while no property changed
     * ({@link #dirty}).
     */
    private byte[] mPrologue;
    private int mPrologueSize;
    private boolean mPrologueDirty = true;
    /** This node's slot in native replay's retained nodes ({@link NodeSync}), 0 for none yet. */
    private int mSyncSlot;
    /** Queued for the next frame's sync; guarded by {@link NodeSync}'s lock. */
    private boolean mSyncQueued;
    /** hwui's static and animation matrices (a parent's static transformation, a view animation), or null. */
    private float[] mStaticMatrix;
    private float[] mAnimationMatrix;

    /** Transform about the node's origin (pivot applied), Android order; see {@link #matrix}. */
    private final float[] mMatrix = {1, 0, 0, 0, 1, 0, 0, 0, 1};
    private boolean mMatrixDirty;
    private boolean mIdentity = true;

    private int mFrameStamp;
    private int mFrameIndex;
    private DisplayList mListOwner;
    private int mListGeneration;
    private int mListIndex;

    public RenderNode(String name) {
        this(name, RecordingCanvas::new);
    }

    /**
     * A node whose recordings go through canvases made by {@code canvasFactory}: the hidden
     * {@code android.view.RenderNode} records with a {@code DisplayListCanvas}.
     */
    @Internal
    public RenderNode(String name, Function<DisplayList, Canvas> canvasFactory) {
        mCanvasFactory = canvasFactory;
    }

    // ---- recording ----

    public RecordingCanvas beginRecording(int width, int height) {
        return (RecordingCanvas) startRecording(width, height);
    }

    public RecordingCanvas beginRecording() {
        return beginRecording(mRight - mLeft, mBottom - mTop);
    }

    /** {@link #beginRecording(int, int)} returning this node's canvas type. */
    @Internal
    public Canvas startRecording(int width, int height) {
        if (mRecordingCanvas != null) {
            throw new IllegalStateException(
                    "Recording currently in progress - missing #endRecording() call?");
        }
        if (mList == null) {
            mList = new DisplayList(mCanvasFactory);
        }
        mRecordingCanvas = mList.beginRecording(width, height);
        if (mRecordingCanvas instanceof RecordingCanvas) {
            ((RecordingCanvas) mRecordingCanvas).mNode = this;
        }
        return mRecordingCanvas;
    }

    public void endRecording() {
        if (mRecordingCanvas == null) {
            throw new IllegalStateException("No recording in progress, forgot to call "
                    + "#beginRecording()?");
        }
        mList.endRecording();
        mRecordingCanvas = null;
        mValid = true;
        boolean drawsReceiver = false;
        for (int i = 0, n = mList.nodeCount(); i < n; i++) {
            if (mList.nodeAt(i).mProjectionReceiver) {
                drawsReceiver = true;
                break;
            }
        }
        mPrologueDirty |= drawsReceiver != mDrawsReceiver;
        mDrawsReceiver = drawsReceiver;
        changed();
    }

    public boolean hasDisplayList() {
        return mValid;
    }

    /** Frees the recording; the node draws nothing until it records again. */
    public void discardDisplayList() {
        if (mRecordingCanvas == null) {
            mList = null;
        }
        mValid = false;
        changed();
    }

    public long computeApproximateMemoryUsage() {
        return 256 + (mList == null ? 0 : mList.buffer().capacity());
    }

    public long getUniqueId() {
        return mId;
    }

    /** Notes a property change ({@code changed}) for the cached prologue; returns it. */
    private boolean dirty(boolean changed) {
        if (changed) {
            mPrologueDirty = true;
            changed();
        }
        return changed;
    }

    /** Queues the node for the next frame's sync, once native replay keeps it. */
    private void changed() {
        // Unsynchronized pre-check; NodeSync checks again under its lock.
        if (mSyncSlot != 0 && !mSyncQueued) {
            NodeSync.queue(this);
        }
    }

    // ---- position ----

    public boolean setPosition(int left, int top, int right, int bottom) {
        if (mLeft == left && mTop == top && mRight == right && mBottom == bottom) {
            return false;
        }
        boolean resized = right - left != mRight - mLeft || bottom - top != mBottom - mTop;
        mLeft = left;
        mTop = top;
        mRight = right;
        mBottom = bottom;
        if (resized && !mPivotSet) {
            mMatrixDirty = true;
        }
        return dirty(true);
    }

    public boolean setPosition(Rect position) {
        return setPosition(position.left, position.top, position.right, position.bottom);
    }

    /** Hidden AOSP name of {@link #setPosition(int, int, int, int)}. */
    @Internal
    public boolean setLeftTopRightBottom(int left, int top, int right, int bottom) {
        return setPosition(left, top, right, bottom);
    }

    public boolean offsetLeftAndRight(int offset) {
        return offset != 0 && setPosition(mLeft + offset, mTop, mRight + offset, mBottom);
    }

    public boolean offsetTopAndBottom(int offset) {
        return offset != 0 && setPosition(mLeft, mTop + offset, mRight, mBottom + offset);
    }

    public int getLeft() {
        return mLeft;
    }

    public int getTop() {
        return mTop;
    }

    public int getRight() {
        return mRight;
    }

    public int getBottom() {
        return mBottom;
    }

    public int getWidth() {
        return mRight - mLeft;
    }

    public int getHeight() {
        return mBottom - mTop;
    }

    // ---- transform ----

    private boolean transform(float old, float value) {
        if (old == value) {
            return false;
        }
        mMatrixDirty = true;
        return true;
    }

    public boolean setTranslationX(float translationX) {
        boolean c = transform(mTranslationX, translationX);
        mTranslationX = translationX;
        return dirty(c);
    }

    public boolean setTranslationY(float translationY) {
        boolean c = transform(mTranslationY, translationY);
        mTranslationY = translationY;
        return dirty(c);
    }

    public boolean setTranslationZ(float translationZ) {
        boolean c = mTranslationZ != translationZ;
        mTranslationZ = translationZ;
        return dirty(c);
    }

    public boolean setScaleX(float scaleX) {
        boolean c = transform(mScaleX, scaleX);
        mScaleX = scaleX;
        return dirty(c);
    }

    public boolean setScaleY(float scaleY) {
        boolean c = transform(mScaleY, scaleY);
        mScaleY = scaleY;
        return dirty(c);
    }

    public boolean setRotationX(float rotationX) {
        boolean c = transform(mRotationX, rotationX);
        mRotationX = rotationX;
        return dirty(c);
    }

    public boolean setRotationY(float rotationY) {
        boolean c = transform(mRotationY, rotationY);
        mRotationY = rotationY;
        return dirty(c);
    }

    public boolean setRotationZ(float rotation) {
        boolean c = transform(mRotationZ, rotation);
        mRotationZ = rotation;
        return dirty(c);
    }

    public boolean setPivotX(float pivotX) {
        boolean c = !mPivotSet || mPivotX != pivotX;
        mPivotX = pivotX;
        mPivotSet = true;
        mMatrixDirty |= c;
        return dirty(c);
    }

    public boolean setPivotY(float pivotY) {
        boolean c = !mPivotSet || mPivotY != pivotY;
        mPivotY = pivotY;
        mPivotSet = true;
        mMatrixDirty |= c;
        return dirty(c);
    }

    public boolean resetPivot() {
        boolean c = mPivotSet;
        mPivotSet = false;
        mMatrixDirty |= c;
        return dirty(c);
    }

    public boolean isPivotExplicitlySet() {
        return mPivotSet;
    }

    /**
     * The matrix of a parent's static transformation (hidden AOSP {@code setStaticMatrix}),
     * applied after the move to the node's position, before the animation matrix; null for none.
     */
    @Internal
    public boolean setStaticMatrix(Matrix matrix) {
        boolean c = matrix != null || mStaticMatrix != null;
        mStaticMatrix = values(matrix, mStaticMatrix);
        return dirty(c);
    }

    /**
     * A view animation's matrix (hidden AOSP {@code setAnimationMatrix}), applied before the
     * node's own transform; null for none.
     */
    @Internal
    public boolean setAnimationMatrix(Matrix matrix) {
        boolean c = matrix != null || mAnimationMatrix != null;
        mAnimationMatrix = values(matrix, mAnimationMatrix);
        return dirty(c);
    }

    /** {@code matrix}'s values, in {@code reuse} if not null; null for null or identity. */
    private static float[] values(Matrix matrix, float[] reuse) {
        if (matrix == null || matrix.isIdentity()) {
            return null;
        }
        float[] m = reuse != null ? reuse : new float[9];
        matrix.getValues(m);
        return m;
    }

    public boolean setCameraDistance(float distance) {
        if (!Float.isFinite(distance) || distance < 0) {
            throw new IllegalArgumentException("distance must be finite & positive, given="
                    + distance);
        }
        boolean c = transform(mCameraDistance, distance);
        mCameraDistance = distance;
        return dirty(c);
    }

    public float getTranslationX() {
        return mTranslationX;
    }

    public float getTranslationY() {
        return mTranslationY;
    }

    public float getTranslationZ() {
        return mTranslationZ;
    }

    public float getScaleX() {
        return mScaleX;
    }

    public float getScaleY() {
        return mScaleY;
    }

    public float getRotationX() {
        return mRotationX;
    }

    public float getRotationY() {
        return mRotationY;
    }

    public float getRotationZ() {
        return mRotationZ;
    }

    public float getPivotX() {
        matrix();
        return mPivotX;
    }

    public float getPivotY() {
        matrix();
        return mPivotY;
    }

    public float getCameraDistance() {
        return mCameraDistance;
    }

    public boolean hasIdentityMatrix() {
        matrix();
        return mIdentity;
    }

    public void getMatrix(Matrix outMatrix) {
        outMatrix.setValues(matrix());
    }

    public void getInverseMatrix(Matrix outMatrix) {
        outMatrix.setValues(matrix());
        outMatrix.invert(outMatrix);
    }

    /**
     * The transform about the node's origin (hwui {@code RenderProperties::updateMatrix}):
     * translation, then rotation and scale about the pivot (the center unless set), or, with
     * an X or Y rotation, a camera projection (Skia {@code Sk3DView}: camera
     * {@link #getCameraDistance} inches, 72 px each, behind the node).
     */
    private float[] matrix() {
        if (!mMatrixDirty) {
            return mMatrix;
        }
        mMatrixDirty = false;
        if (!mPivotSet) {
            mPivotX = (mRight - mLeft) / 2f;
            mPivotY = (mBottom - mTop) / 2f;
        }
        final float[] m = mMatrix;
        final float px = mPivotX, py = mPivotY, sx = mScaleX, sy = mScaleY;
        if (mRotationX == 0 && mRotationY == 0) {
            // T(t) * R(rotation about p) * S(scale about p).
            double r = Math.toRadians(mRotationZ);
            float cos = (float) Math.cos(r), sin = (float) Math.sin(r);
            if (mRotationZ == 0) {
                cos = 1;
                sin = 0;
            }
            m[0] = cos * sx;
            m[1] = -sin * sy;
            m[3] = sin * sx;
            m[4] = cos * sy;
            m[2] = mTranslationX + px - m[0] * px - m[1] * py;
            m[5] = mTranslationY + py - m[3] * px - m[4] * py;
            m[6] = 0;
            m[7] = 0;
            m[8] = 1;
        } else {
            // R = Rx(rx) * Ry'(ry) * Rz(-rz) (Sk3DView: Y about (0,-1,0)); the camera at
            // z = -72 * distance projects (x, y, 0) to [R00 -R01 0; -R10 R11 0;
            // R20/d -R21/d 1] with d = 72 * distance.
            double ax = Math.toRadians(mRotationX), ay = Math.toRadians(mRotationY);
            double az = Math.toRadians(-mRotationZ);
            double cx = Math.cos(ax), snx = Math.sin(ax);
            double cy = Math.cos(ay), sny = Math.sin(ay);
            double cz = Math.cos(az), snz = Math.sin(az);
            // Rx * Ry' with Ry' = [cy 0 -sny; 0 1 0; sny 0 cy].
            double a00 = cy, a01 = 0, a02 = -sny;
            double a10 = -snx * sny, a11 = cx, a12 = -snx * cy;
            double a20 = cx * sny, a21 = snx, a22 = cx * cy;
            // ... * Rz with Rz = [cz -snz 0; snz cz 0; 0 0 1]: only the first two columns.
            double r00 = a00 * cz + a01 * snz, r01 = -a00 * snz + a01 * cz;
            double r10 = a10 * cz + a11 * snz, r11 = -a10 * snz + a11 * cz;
            double r20 = a20 * cz + a21 * snz, r21 = -a20 * snz + a21 * cz;
            double d = 72.0 * mCameraDistance;
            // Camera matrix C, then C * T(-p) moved by +p + t, applied after S(scale about p).
            double c00 = r00, c01 = -r01, c10 = -r10, c11 = r11, c20 = r20 / d, c21 = -r21 / d;
            // C' = T(p + t) * C * T(-p).
            double tx = px + mTranslationX, ty = py + mTranslationY;
            double w0 = c20, w1 = c21, w2 = 1 - c20 * px - c21 * py;
            double n00 = c00 + tx * w0, n01 = c01 + tx * w1;
            double n02 = -c00 * px - c01 * py + tx * w2;
            double n10 = c10 + ty * w0, n11 = c11 + ty * w1;
            double n12 = -c10 * px - c11 * py + ty * w2;
            // C' * S, S = [sx 0 px - sx*px; 0 sy py - sy*py; 0 0 1].
            double ox = px - sx * px, oy = py - sy * py;
            m[0] = (float) (n00 * sx);
            m[1] = (float) (n01 * sy);
            m[2] = (float) (n00 * ox + n01 * oy + n02);
            m[3] = (float) (n10 * sx);
            m[4] = (float) (n11 * sy);
            m[5] = (float) (n10 * ox + n11 * oy + n12);
            m[6] = (float) (w0 * sx);
            m[7] = (float) (w1 * sy);
            m[8] = (float) (w0 * ox + w1 * oy + w2);
        }
        mIdentity = m[0] == 1 && m[1] == 0 && m[2] == 0 && m[3] == 0 && m[4] == 1 && m[5] == 0
                && m[6] == 0 && m[7] == 0 && m[8] == 1;
        return m;
    }

    // ---- alpha, clips, outline, shadow ----

    public boolean setAlpha(float alpha) {
        boolean c = mAlpha != alpha;
        mAlpha = alpha;
        return dirty(c);
    }

    public float getAlpha() {
        return mAlpha;
    }

    public boolean setHasOverlappingRendering(boolean hasOverlappingRendering) {
        boolean c = mOverlapping != hasOverlappingRendering;
        mOverlapping = hasOverlappingRendering;
        return dirty(c);
    }

    public boolean hasOverlappingRendering() {
        return mOverlapping;
    }

    public boolean setClipToBounds(boolean clipToBounds) {
        boolean c = mClipToBounds != clipToBounds;
        mClipToBounds = clipToBounds;
        return dirty(c);
    }

    public boolean getClipToBounds() {
        return mClipToBounds;
    }

    /** Clips the node to {@code rect} in its own coordinates; null removes the clip. */
    public boolean setClipRect(Rect rect) {
        if (rect == null) {
            boolean c = mHasClipRect;
            mHasClipRect = false;
            return dirty(c);
        }
        boolean c = !mHasClipRect || !mClipRect.equals(rect);
        mHasClipRect = true;
        mClipRect.set(rect);
        return dirty(c);
    }

    public boolean setOutline(Outline outline) {
        if (outline == null) {
            boolean c = mOutline != null;
            mOutline = null;
            return dirty(c);
        }
        if (mOutline == null) {
            mOutline = new Outline(outline);
        } else {
            mOutline.set(outline);
        }
        return dirty(true);
    }

    public boolean setClipToOutline(boolean clipToOutline) {
        boolean c = mClipToOutline != clipToOutline;
        mClipToOutline = clipToOutline;
        return dirty(c);
    }

    public boolean getClipToOutline() {
        return mClipToOutline;
    }

    public boolean setElevation(float lift) {
        boolean c = mElevation != lift;
        mElevation = lift;
        return dirty(c);
    }

    public float getElevation() {
        return mElevation;
    }

    public boolean hasShadow() {
        return mElevation + mTranslationZ > 0 && mOutline != null && !mOutline.isEmpty()
                && mOutline.getAlpha() != 0;
    }

    public boolean setAmbientShadowColor(int color) {
        boolean c = mAmbientShadowColor != color;
        mAmbientShadowColor = color;
        return dirty(c);
    }

    public int getAmbientShadowColor() {
        return mAmbientShadowColor;
    }

    public boolean setSpotShadowColor(int color) {
        boolean c = mSpotShadowColor != color;
        mSpotShadowColor = color;
        return dirty(c);
    }

    public int getSpotShadowColor() {
        return mSpotShadowColor;
    }

    // ---- layers and effects ----

    public boolean setUseCompositingLayer(boolean forceToLayer, Paint paint) {
        boolean c = mCompositingLayer != forceToLayer || mLayerPaint != paint;
        mCompositingLayer = forceToLayer;
        mLayerPaint = paint;
        // hwui copies the paint's alpha, blend mode and color filter on every call: the same
        // paint changed in place takes effect here too.
        dirty(c || paint != null);
        return c;
    }

    public boolean getUseCompositingLayer() {
        return mCompositingLayer;
    }

    /**
     * Whether the compositing layer is a software one ({@code View.LAYER_TYPE_SOFTWARE}):
     * rendered by the CPU into a bitmap, rather than by the renderer.
     */
    @Internal
    public void setSoftwareLayer(boolean software) {
        dirty(mSoftwareLayer != software);
        mSoftwareLayer = software;
    }

    public boolean setRenderEffect(RenderEffect renderEffect) {
        boolean c = mRenderEffect != renderEffect;
        mRenderEffect = renderEffect;
        return dirty(c);
    }

    /**
     * Hidden AOSP: stretches the node's drawing by an overscroll of {@code vecX, vecY} (-1..1
     * of its size), at most {@code maxStretchAmountX, Y} px; an edge effect calls it on the node
     * recording ({@link RecordingCanvas#mNode}). Stretches merge until {@link #clearStretch}.
     */
    @Internal
    public boolean stretch(float vecX, float vecY, float maxStretchAmountX,
            float maxStretchAmountY) {
        if (Float.isInfinite(vecX) || Float.isNaN(vecX) || Float.isInfinite(vecY)
                || Float.isNaN(vecY)) {
            throw new IllegalArgumentException("vec must be finite");
        }
        if (mStretch == null) {
            mStretch = new StretchEffect();
        }
        mStretch.stretch(vecX, vecY, maxStretchAmountX, maxStretchAmountY);
        return dirty(true);
    }

    /** Hidden AOSP: drops the stretch (a view does before it records again). */
    @Internal
    public boolean clearStretch() {
        if (mStretch == null || mStretch.isEmpty()) {
            return false;
        }
        mStretch.setEmpty();
        return dirty(true);
    }

    public boolean setForceDarkAllowed(boolean allow) {
        boolean c = mForceDarkAllowed != allow;
        mForceDarkAllowed = allow;
        return dirty(c);
    }

    public boolean isForceDarkAllowed() {
        return mForceDarkAllowed;
    }

    public boolean setProjectBackwards(boolean shouldProject) {
        boolean c = mProjectBackwards != shouldProject;
        mProjectBackwards = shouldProject;
        return dirty(c);
    }

    public boolean setProjectionReceiver(boolean shouldReceive) {
        boolean c = mProjectionReceiver != shouldReceive;
        mProjectionReceiver = shouldReceive;
        return dirty(c);
    }

    // ---- hand-off (droiduin.graphics.Frame) ----

    /**
     * The recording a frame replays for this node, or null when it draws nothing: no complete
     * recording (none yet, discarded, or being re-recorded) or fully transparent.
     */
    @Internal
    public DisplayList frameList() {
        return mValid && mRecordingCanvas == null && mAlpha > 0 ? mList : null;
    }

    /** This node's index in the frame being built with {@code stamp}, or -1. */
    @Internal
    public int frameIndex(int stamp) {
        return mFrameStamp == stamp ? mFrameIndex : -1;
    }

    @Internal
    public void setFrameIndex(int stamp, int index) {
        mFrameStamp = stamp;
        mFrameIndex = index;
    }

    /** Node table index of this node in {@code list}'s recording {@code generation}, or -1. */
    @Internal
    public int listIndex(DisplayList list, int generation) {
        return mListOwner == list && mListGeneration == generation ? mListIndex : -1;
    }

    @Internal
    public void setListIndex(DisplayList list, int generation, int index) {
        mListOwner = list;
        mListGeneration = generation;
        mListIndex = index;
    }

    /** Whether a recording is in progress: a sync keeps the node's last complete one. */
    @Internal
    public boolean isRecording() {
        return mRecordingCanvas != null;
    }

    /** {@link #mSyncSlot}. */
    @Internal
    public int syncSlot() {
        return mSyncSlot;
    }

    @Internal
    public void setSyncSlot(int slot) {
        mSyncSlot = slot;
    }

    /** {@link #mSyncQueued}; only under {@link NodeSync}'s lock. */
    @Internal
    public boolean syncQueued() {
        return mSyncQueued;
    }

    @Internal
    public void setSyncQueued(boolean queued) {
        mSyncQueued = queued;
    }

    /**
     * Writes the ops that apply this node's properties before its recording replays (hwui
     * {@code RenderNodeDrawable}): move to its position, its transform, the bounds and clip
     * rect clips, the outline clip, then an alpha or effect layer over its bounds (or for a
     * node without overlapping rendering, its alpha multiplied into each draw), or the cached
     * compositing layer (with the node's alpha). Allocation-free; call under
     * {@link DisplayList#HANDLE_LOCK}.
     */
    @Internal
    public void writeProperties(DisplayList p) {
        if (!mPrologueDirty && mPrologue != null) {
            p.ensure(mPrologueSize);
            p.bytes(mPrologue, mPrologueSize);
            return;
        }
        final int start = p.size();
        writeFreshProperties(p);
        final int size = p.size() - start;
        if (mPrologue == null || mPrologue.length < size) {
            mPrologue = new byte[Math.max(size, 64)];
        }
        p.buffer().get(start, mPrologue, 0, size);
        mPrologueSize = size;
        mPrologueDirty = false;
    }

    /** {@link #writeProperties}, encoded anew. */
    private void writeFreshProperties(DisplayList p) {
        final float w = mRight - mLeft, h = mBottom - mTop;
        // hwui applies an overscroll stretch to the node's drawing, inside its render effect.
        final RenderEffect effect = mStretch == null || mStretch.isEmpty() ? mRenderEffect
                : mRenderEffect == null ? mStretch.renderEffect(w, h)
                : RenderEffect.createChainEffect(mRenderEffect, mStretch.renderEffect(w, h));
        writeProjection(p);
        if (mLeft != 0 || mTop != 0) {
            p.op(Op.TRANSLATE, 0, 8);
            p.f(mLeft);
            p.f(mTop);
        }
        if (mStaticMatrix != null) {
            p.op(Op.CONCAT, 0, 36);
            p.floats(mStaticMatrix, 0, 9);
        }
        if (mAnimationMatrix != null) {
            p.op(Op.CONCAT, 0, 36);
            p.floats(mAnimationMatrix, 0, 9);
        }
        float[] m = matrix();
        if (!mIdentity) {
            p.op(Op.CONCAT, 0, 36);
            p.floats(m, 0, 9);
        }
        if (hasShadow()) {
            writeShadow(p);
        }
        if (mClipToBounds) {
            clipRect(p, 0, 0, w, h);
        }
        if (mHasClipRect) {
            clipRect(p, mClipRect.left, mClipRect.top, mClipRect.right, mClipRect.bottom);
        }
        Outline o = mOutline;
        if (mClipToOutline && o != null && !o.isEmpty()) {
            // hwui RenderNodeDrawable's clipOutline: a round rect is clipped as one,
            // anti-aliased (Skia's analytic round-rect clip, not a path's on the GPU), a
            // plain rect without anti-aliasing, a path as an anti-aliased path.
            if (o.mMode == Outline.MODE_PATH) {
                p.op(Op.CLIP_PATH, 0, 4);
                p.i(1);
                o.mPath.write(p);
            } else if (o.mRadius > 0) {
                Rect r = o.mRect;
                p.op(Op.CLIP_RRECT, 0, 20);
                p.f(r.left);
                p.f(r.top);
                p.f(r.right);
                p.f(r.bottom);
                p.f(o.mRadius);
            } else {
                Rect r = o.mRect;
                clipRect(p, r.left, r.top, r.right, r.bottom);
            }
        }
        if (mCompositingLayer) {
            // Isolates the node's drawing even without a paint (Compose's offscreen strategy):
            // its blend modes (a DST_IN fade) never reach what is beneath.
            int alpha = mLayerPaint != null ? mLayerPaint.getAlpha() : 255;
            Canvas.writeLayer(p, mSoftwareLayer, w, h, Math.round(alpha * mAlpha), mLayerPaint,
                    effect);
            return;
        }
        if (mAlpha < 1 && !mOverlapping && effect == null) {
            // hwui multiplies the alpha into each draw, with no layer and nothing clipped
            // (RenderNodeDrawable::setViewProperties; a render effect makes a layer anyway).
            p.op(Op.MODULATE_ALPHA, 0, 4);
            p.f(mAlpha);
        } else if (mAlpha < 1 && effect == null) {
            // hwui's layer (promoted to one, RenderProperties::promotedToLayer) is the node's
            // size: what it draws outside its bounds is cut.
            p.op(Op.SAVE_LAYER_ALPHA, 0, 24);
            p.f(0);
            p.f(0);
            p.f(w);
            p.f(h);
            p.i(1);
            p.i(Math.round(255 * mAlpha));
        }
        if (effect != null) {
            // One layer with the alpha in its paint, as hwui composites a node's layer: an
            // alpha layer of the node's size around it would cut what the effect draws past
            // the node (Compose's blurred shadows).
            Canvas.writeEffectLayer(p, 0, 0, w, h, Math.round(255 * mAlpha), effect);
        }
    }

    /**
     * Appends this node's drawing properties for a frame dump ({@code droiduin.dump_frame}):
     * bounds, transform, alpha and overlapping rendering, clips, elevation, layer and render
     * effect. Nothing the app draws.
     */
    @Internal
    public void describe(StringBuilder sb) {
        sb.append("node ").append(mId)
                .append(" bounds=(").append(mLeft).append(',').append(mTop).append(',')
                .append(mRight).append(',').append(mBottom).append(')')
                .append(" alpha=").append(mAlpha)
                .append(" overlappingRendering=").append(mOverlapping)
                .append(" clipToBounds=").append(mClipToBounds);
        if (mHasClipRect) {
            sb.append(" clipRect=").append(mClipRect.toShortString());
        }
        Outline o = mOutline;
        if (mAnimationMatrix != null) {
            sb.append(" animationMatrix");
        }
        if (o != null && !o.isEmpty()) {
            sb.append(" outline=").append(o.mMode == Outline.MODE_PATH ? "path" : "rect "
                    + o.mRect.toShortString() + " radius " + o.mRadius)
                    .append(" outlineAlpha=").append(o.getAlpha());
        }
        if (mClipToOutline) {
            sb.append(" clipToOutline");
        }
        if (mElevation != 0 || mTranslationZ != 0) {
            sb.append(" elevation=").append(mElevation).append(" translationZ=")
                    .append(mTranslationZ);
        }
        float[] m = matrix();
        if (!mIdentity) {
            sb.append(" matrix=[");
            for (int i = 0; i < 9; i++) {
                sb.append(i == 0 ? "" : " ").append(m[i]);
            }
            sb.append(']');
        }
        if (mCompositingLayer) {
            sb.append(" layer=").append(mSoftwareLayer ? "software" : "hardware");
            if (mLayerPaint != null) {
                sb.append(" layerPaintAlpha=").append(mLayerPaint.getAlpha())
                        .append(mLayerPaint.getColorFilter() != null ? " layerColorFilter" : "")
                        .append(mLayerPaint.getBlendMode() != null
                                ? " layerBlendMode=" + mLayerPaint.getBlendMode() : "");
            }
        }
        if (mRenderEffect != null) {
            sb.append(" renderEffect");
        }
        if (mProjectBackwards || mProjectionReceiver) {
            sb.append(mProjectBackwards ? " projectBackwards" : "")
                    .append(mProjectionReceiver ? " projectionReceiver" : "");
        }
    }

    /**
     * The {@code PROJECTION} op (first in the prologue, when any flag is set): whether the
     * node projects backwards or is a projection receiver, and, when its own list draws a
     * receiver, its outline, which clips the nodes projected there (hwui
     * {@code mProjectedOutline}).
     */
    private void writeProjection(DisplayList p) {
        int flags = (mProjectBackwards ? PROJECT_BACKWARDS : 0)
                | (mProjectionReceiver ? PROJECTION_RECEIVER : 0);
        final Outline o = mOutline;
        if (o != null && !o.isEmpty() && mDrawsReceiver) {
            flags |= PROJECTION_OUTLINE;
        }
        if (flags == 0) {
            return;
        }
        p.op(Op.PROJECTION, 0, (flags & PROJECTION_OUTLINE) != 0 ? 28 : 4);
        p.i(flags);
        if ((flags & PROJECTION_OUTLINE) != 0) {
            writeOutline(p, o.mMode == Outline.MODE_PATH ? o.mPath : null, o.mRect,
                    Math.max(o.mRadius, 0));
        }
    }

    /** An outline record: i kind, 0 round rect (f l t r b radius), 1 path. */
    private static void writeOutline(DisplayList p, Path path, Rect r, float radius) {
        if (path != null) {
            p.i(1);
            path.write(p);
        } else {
            p.i(0);
            p.f(r.left);
            p.f(r.top);
            p.f(r.right);
            p.f(r.bottom);
            p.f(radius);
        }
    }

    /**
     * The elevation shadow, drawn only when a reorder section draws the node (hwui
     * {@code EndReorderBarrierDrawable::drawShadow}): in the node's transformed space, under the
     * light of the frame replaying it ({@link droiduin.graphics.ShadowLight#beginWindowFrame},
     * which also scales the colors' alpha, with the node's and the outline's alpha). The
     * outline is cut to the clip rect when it reaches past it; under an X or Y rotation it lies
     * on the node's tilted Z plane.
     */
    private void writeShadow(DisplayList p) {
        float casterAlpha = mAlpha * mOutline.getAlpha();
        if (casterAlpha <= 0 || mScaleX == 0 || mScaleY == 0) {
            return;
        }
        Outline o = mOutline;
        Path path = o.mMode == Outline.MODE_PATH ? o.mPath : null;
        if (mHasClipRect) {
            if (mClipRect.isEmpty()) {
                return;
            }
            if (path == null) {
                sOutlinePath.rewind();
                sOutlinePath.addRoundRect(o.mRect.left, o.mRect.top, o.mRect.right,
                        o.mRect.bottom, Math.max(o.mRadius, 0), Math.max(o.mRadius, 0),
                        Path.Direction.CW);
                path = sOutlinePath;
            }
            path.computeBounds(sBounds);
            if (!(mClipRect.left <= sBounds.left && mClipRect.top <= sBounds.top
                    && mClipRect.right >= sBounds.right && mClipRect.bottom >= sBounds.bottom)) {
                sClipPath.rewind();
                sClipPath.addRect(mClipRect.left, mClipRect.top, mClipRect.right,
                        mClipRect.bottom, Path.Direction.CW);
                sShadowPath.op(path, sClipPath, Path.Op.INTERSECT);
                path = sShadowPath;
            } else if (o.mMode != Outline.MODE_PATH) {
                path = null;
            }
        }
        p.op(Op.DRAW_SHADOW, 1, path != null ? 28 : 48);
        writeZPlane(p, mElevation + mTranslationZ);
        p.f(casterAlpha);
        p.i(mAmbientShadowColor);
        p.i(mSpotShadowColor);
        writeOutline(p, path, o.mRect, Math.max(o.mRadius, 0));
    }

    /**
     * The shadow's Z plane {@code z = a·x + b·y + c} over the node's own coordinates: flat at
     * {@code z} unless rotated about X or Y, then row 2 of hwui's 3D transform
     * ({@code applyViewPropertyTransforms(.., true)}: translate(pivot + translation, z) ·
     * rotateX · rotateY · rotateZ · scale · translate(-pivot)).
     */
    private void writeZPlane(DisplayList p, float z) {
        if (mRotationX == 0 && mRotationY == 0) {
            p.f(0);
            p.f(0);
            p.f(z);
            return;
        }
        matrix(); // resolves the pivot
        double ax = Math.toRadians(mRotationX), ay = Math.toRadians(mRotationY);
        double az = Math.toRadians(mRotationZ);
        double cx = Math.cos(ax), sx = Math.sin(ax), sy = Math.sin(ay);
        double cz = Math.cos(az), sz = Math.sin(az);
        // Row 2 of Rx · Ry is (-cx·sy, sx, cx·cy); times Rz, its first two columns.
        double r20 = -cx * sy * cz + sx * sz;
        double r21 = cx * sy * sz + sx * cz;
        double a = r20 * mScaleX, b = r21 * mScaleY;
        p.f((float) a);
        p.f((float) b);
        p.f((float) (z - a * mPivotX - b * mPivotY));
    }

    private static void clipRect(DisplayList p, float l, float t, float r, float b) {
        p.op(Op.CLIP_RECT, 0, 20);
        p.f(l);
        p.f(t);
        p.f(r);
        p.f(b);
        p.i(1);
    }
}
