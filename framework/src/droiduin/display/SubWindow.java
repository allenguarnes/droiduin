package droiduin.display;

import android.graphics.Canvas;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.WindowManager;

import droiduin.graphics.DisplayList;
import droiduin.view.ViewRoot;

import java.util.ArrayList;

/**
 * The native surface of a window added through {@code WindowManager.addView} on top of
 * another one (its parent): {@link #DIALOG} is a toplevel transient for the parent,
 * {@link #POPUP} an {@code xdg_popup}, {@link #TOAST} a popup without grab or input.
 *
 * <p>The surface opens once the root has measured its content ({@link #contentSize}): a
 * dialog is a toplevel of that size, a popup is placed by a positioner that mirrors how
 * Android places sub-windows, {@code Gravity.apply(gravity, size, parentFrame, x, y)}: the
 * anchor rect is the parent's bounds, the anchor and gravity edges come from the window
 * gravity and the offset from {@code x}/{@code y}. A popup grabs the seat when it is
 * focusable, touchable and touch-modal. Content size or placement changes resize or
 * reposition it. Without a display, or while the parent has no surface, the window is laid
 * out and drawn into a display list only, and {@link #drawAll} composites it into the
 * Activity's headless snapshot at the place Android would put it. xdg-shell wants a parent
 * mapped before its children, so a surface opens only once its parent has a frame on screen
 * (a dialog shown in {@code onCreate} waits for the Activity's first frame).
 *
 * <p>Popups and toasts get AOSP's surface insets
 * ({@code WindowManager.LayoutParams.surfaceInsets}): the root's Z, twice, on every side
 * (ViewRootImpl.setView), or what the window set itself (PopupWindow: its background's
 * elevation). The surface is that much larger than the content, which is drawn offset by the
 * insets so an elevation shadow around it is not cut off. The content is the popup's window
 * geometry, so it is placed (and kept on screen) as without insets, and its input region, so
 * the pointer goes through the shadow to the window below; input is surface-local minus the
 * insets. No opaque region is set (the content may have rounded or translucent edges).
 * Dialogs are toplevels with server-side decorations: the compositor draws their frame and
 * shadow, so they get no insets.
 *
 * <p>The compositor closing the surface (popup_done, or a dialog's close button) runs the
 * close action the window manager supplies (an outside touch, or Back).
 */
public final class SubWindow extends Surface {
    public static final int POPUP = 0;
    public static final int DIALOG = 1;
    public static final int TOAST = 2;

    // xdg_positioner anchor/gravity values: none, top, bottom, left, right, then corners.
    private static final int[][] EDGES = {
        // vertical: center, top, bottom; horizontal: center, left, right
        {0, 3, 4}, {1, 5, 7}, {2, 6, 8},
    };

    /** Open sub-windows, oldest first (the stacking order). */
    private static final ArrayList<SubWindow> sOpen = new ArrayList<>();

    private final ViewRoot mRoot;
    /** The window this one is on top of; null when there is none (laid out headless). */
    private ViewRoot mParent;
    private final int mKind;
    private final String mPackageName;
    private final Runnable mOnClose;
    private final DisplayList mList = DisplayList.forWindow();
    private final Input mInput = new Input();
    private final Handler mHandler = new Handler(Looper.myLooper());
    /** Retries {@link #open} while the parent is not mapped yet. */
    private final Runnable mOpenRetry = new Runnable() {
        @Override
        public void run() {
            if (mId < 0 && !mClosed && mWidth > 0) {
                open();
                if (mId >= 0) {
                    mRoot.invalidate();
                }
            }
        }
    };
    /** How often to look for the parent's first frame. */
    private static final long OPEN_RETRY_MS = 16;
    private WindowManager.LayoutParams mParams;
    private int mId = -1;
    private boolean mConfigured;
    private boolean mDrawnUnconfigured;
    private boolean mCallbackPending;
    private boolean mClosed;
    /** Content size from the last measure; 0 until the first. */
    private int mWidth;
    private int mHeight;
    /** Placement in the parent, px: computed, then as the compositor reports it. */
    private final Rect mFrame = new Rect();
    private final int[] mPlace = new int[8];
    /** Surface insets around the content, px; empty for dialogs. */
    private final Rect mInsets = new Rect();

    /**
     * A surface for {@code root}, on top of {@code parent}; {@code onClose} runs when the
     * compositor closes it. Call {@link #attach} to start drawing into it.
     */
    public SubWindow(ViewRoot root, ViewRoot parent, int kind, WindowManager.LayoutParams params,
            String packageName, Runnable onClose) {
        mRoot = root;
        mParent = parent;
        mKind = kind;
        mParams = params;
        mPackageName = packageName;
        mOnClose = onClose;
    }

    /** Makes this the root's frame sink; the surface opens after its first measure. */
    public void attach() {
        if (mKind != DIALOG) {
            // AOSP ViewRootImpl.setView: insets for the root's Z unless set by the window.
            if (!mParams.hasManualSurfaceInsets) {
                mParams.setSurfaceInsets(mRoot.getView(), false, true);
            }
            mInsets.set(mParams.surfaceInsets);
        }
        sOpen.add(this);
        mRoot.setFrameSink(this);
    }

    /** New attributes from {@code updateViewLayout}: moves the popup if its place changed. */
    public void setParams(WindowManager.LayoutParams params) {
        mParams = params;
        // ponytail: new insets apply only before the surface opens (they would need a new
        // input region); AOSP changes them only for manual insets (PhoneWindow.setElevation).
        if (mKind != DIALOG && mId < 0 && !params.preservePreviousSurfaceInsets) {
            mInsets.set(params.surfaceInsets);
        }
        if (mWidth > 0) {
            place();
        }
    }

    @Override
    int id() {
        return mId;
    }

    /** Destroys the surface; the root stops drawing into it. */
    public void destroy() {
        sOpen.remove(this);
        mHandler.removeCallbacks(mOpenRetry);
        mInput.reset();
        mClosed = true;
        if (mId >= 0) {
            Bridge.destroy(mId);
            mId = -1;
        }
        if (mCallbackPending) {
            mCallbackPending = false;
            Window.subCallbackDone(false);
        }
    }

    /** Draws every open sub-window's views at its place, for the headless snapshot. */
    static void drawAll(Canvas canvas) {
        for (SubWindow w : sOpen) {
            if (w.mWidth == 0 || w.mRoot.getView().getWidth() == 0) {
                continue;
            }
            int save = canvas.save();
            canvas.translate(w.absoluteLeft(), w.absoluteTop());
            final Rect in = w.mInsets;
            canvas.clipRect(-in.left, -in.top, w.mRoot.getWidth() + in.right,
                    w.mRoot.getHeight() + in.bottom);
            w.mRoot.drawContent(canvas);
            canvas.restoreToCount(save);
        }
    }

    private int absoluteLeft() {
        SubWindow parent = of(mParent);
        return mFrame.left + (parent != null ? parent.absoluteLeft() : 0);
    }

    private int absoluteTop() {
        SubWindow parent = of(mParent);
        return mFrame.top + (parent != null ? parent.absoluteTop() : 0);
    }

    private static SubWindow of(ViewRoot root) {
        for (SubWindow w : sOpen) {
            if (w.mRoot == root) {
                return w;
            }
        }
        return null;
    }

    // ---- placement ----

    @Override
    public void contentSize(int width, int height) {
        if (width == mWidth && height == mHeight) {
            return;
        }
        mWidth = width;
        mHeight = height;
        place();
    }

    /** Computes the frame in the parent and opens, moves or resizes the surface to match. */
    private void place() {
        final int pw = mParent != null ? mParent.getWidth() : mWidth;
        final int ph = mParent != null ? mParent.getHeight() : mHeight;
        int gravity = mParams.gravity;
        if (gravity == 0) {
            gravity = mKind == DIALOG ? Gravity.CENTER : Gravity.TOP | Gravity.LEFT;
        }
        gravity = Gravity.getAbsoluteGravity(gravity, android.view.View.LAYOUT_DIRECTION_LTR);
        Rect old = new Rect(mFrame);
        Gravity.apply(gravity, mWidth, mHeight, new Rect(0, 0, pw, ph), mParams.x, mParams.y,
                mFrame);
        placement(gravity, mParams.x, mParams.y, pw, ph, mPlace);
        updateWindowPosition();
        if (mClosed) {
            return;
        }
        if (mId < 0) {
            open();
        } else if (mKind == DIALOG) {
            Bridge.resize(mId, mWidth, mHeight);
        } else if (!old.equals(mFrame)) {
            Bridge.reposition(mId, mPlace, mWidth, mHeight);
        }
    }

    private void open() {
        final Surface parent = mParent != null && mParent.getFrameSink() instanceof Surface
                ? (Surface) mParent.getFrameSink() : null;
        final int parentId = Bridge.idOf(parent);
        if (parentId < 0) {
            return; // headless, or the parent has no surface yet
        }
        if (!parent.mapped) {
            mHandler.removeCallbacks(mOpenRetry);
            mHandler.postDelayed(mOpenRetry, OPEN_RETRY_MS);
            return;
        }
        final int flags = mParams.flags;
        if (mKind == DIALOG) {
            final boolean modal = (flags & (WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                    | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL)) == 0;
            CharSequence title = mParams.getTitle();
            mId = Bridge.createDialog(this, parentId, title != null && title.length() > 0
                    ? title.toString() : Window.appLabel(), mPackageName, mWidth, mHeight,
                    modal);
        } else {
            final boolean touchable =
                    (flags & WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) == 0;
            final boolean grab = mKind == POPUP && touchable
                    && (flags & (WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL)) == 0;
            final boolean input = mKind != TOAST && touchable;
            mId = Bridge.createPopup(this, parentId, mPlace, mWidth, mHeight,
                    (grab ? 1 : 0) | (input ? 0 : 2), mInsets);
        }
        updateIdleInhibit();
        if (mId < 0) {
            android.util.Log.w("SubWindow", "Could not open a surface; drawing headless");
        } else {
            android.view.WindowManagerGlobal.getInstance().frameSinkChanged(mRoot);
        }
    }

    /** The parent window appeared (a dialog shown before its Activity was visible). */
    public void setParent(ViewRoot parent) {
        mParent = parent;
        if (mWidth > 0) {
            place();
        }
    }

    /** Re-opens the surface if it waited for the parent's (call when the parent gets one). */
    public void parentSurfaceChanged() {
        if (mId < 0 && mWidth > 0 && !mClosed) {
            open();
            mRoot.invalidate();
        }
    }

    /**
     * The positioner for a window of gravity {@code gravity} (absolute) at {@code x}, {@code y}
     * in a {@code pw} x {@code ph} parent: anchor rect, anchor, gravity, offset (see
     * {@link Bridge#createPopup}). Android offsets point inward from right and bottom edges.
     */
    static void placement(int gravity, int x, int y, int pw, int ph, int[] out) {
        final int h;
        switch (gravity & Gravity.HORIZONTAL_GRAVITY_MASK) {
            case Gravity.RIGHT: h = 2; x = -x; break;
            case Gravity.CENTER_HORIZONTAL: h = 0; break;
            default: h = 1; break; // left, fill, none
        }
        final int v;
        switch (gravity & Gravity.VERTICAL_GRAVITY_MASK) {
            case Gravity.BOTTOM: v = 2; y = -y; break;
            case Gravity.CENTER_VERTICAL: v = 0; break;
            default: v = 1; break; // top, fill, none
        }
        out[0] = 0;
        out[1] = 0;
        out[2] = Math.max(1, pw);
        out[3] = Math.max(1, ph);
        out[4] = EDGES[v][h];
        // The popup extends away from the anchor edge: the opposite side on each axis.
        out[5] = EDGES[v == 0 ? 0 : 3 - v][h == 0 ? 0 : 3 - h];
        out[6] = x;
        out[7] = y;
    }

    private void updateWindowPosition() {
        mRoot.setWindowPosition(absoluteLeft(), absoluteTop());
    }

    // ---- Surface ----

    @Override
    void onConfigure(int width, int height, float density) {
        mConfigured = true;
        mRoot.setWindowSize(Math.max(1, width - mInsets.left - mInsets.right),
                Math.max(1, height - mInsets.top - mInsets.bottom));
        if (mDrawnUnconfigured) {
            mDrawnUnconfigured = false;
            mRoot.invalidate();
        }
    }

    @Override
    void onPosition(int x, int y) {
        mFrame.offsetTo(x, y);
        updateWindowPosition();
    }

    @Override
    void onFrame() {
        if (mCallbackPending) {
            mCallbackPending = false;
            Window.subCallbackDone(true);
        }
    }

    @Override
    void onClose() {
        mInput.reset();
        if (mClosed) {
            return;
        }
        if (mKind != DIALOG && mId >= 0) {
            // The compositor dismissed the popup: its surface is unmapped for good.
            mClosed = true;
            Bridge.destroy(mId);
            mId = -1;
            if (mCallbackPending) {
                mCallbackPending = false;
                Window.subCallbackDone(false);
            }
        }
        mOnClose.run();
    }

    @Override
    void onFocus(boolean focused) {
        if (!focused) {
            mInput.reset();
        }
        mRoot.setWindowFocus(focused);
    }

    @Override
    ViewRoot root() {
        return mRoot;
    }

    @Override
    Input input() {
        return mInput;
    }

    // ---- FrameSink ----

    @Override
    public Canvas begin(int width, int height) {
        final Rect in = mInsets;
        final Canvas canvas = mList.beginRecording(width + in.left + in.right,
                height + in.top + in.bottom);
        canvas.translate(in.left, in.top);
        return canvas;
    }

    @Override
    int insetLeft() {
        return mInsets.left;
    }

    @Override
    int insetTop() {
        return mInsets.top;
    }

    @Override
    public void end(Canvas canvas) {
        mList.endRecording();
        if (mId < 0) {
            return;
        }
        if (!mConfigured) {
            mDrawnUnconfigured = true;
            return;
        }
        // The display owns the picture from here, even if the submit fails.
        if (Bridge.submit(mId, mList.recordPicture()) && !mCallbackPending) {
            mCallbackPending = true;
            Window.subSubmitted();
        }
    }
}
