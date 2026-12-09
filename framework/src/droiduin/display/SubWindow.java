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
 * another one (its parent): {@link #DIALOG} is a subsurface of the parent's surface,
 * {@link #POPUP} an {@code xdg_popup}, {@link #TOAST} a popup without grab or input; or of an
 * overlay window ({@link #OVERLAY}), which has no parent.
 *
 * <p>The surface opens once the root has measured its content ({@link #contentSize}). Both
 * kinds are placed the way Android's window manager places a window in its parent,
 * {@code Gravity.apply(gravity, size, parentFrame, x, y)}, computed once here
 * ({@link #place}) for the live surface and the headless snapshot alike. A dialog lives inside
 * the parent: its frame is that place, its size clamped to the parent's and moved inside it
 * ({@code Gravity.applyDisplay}), and the subsurface goes exactly there; no compositor
 * decorations, no taskbar entry, and it moves with the parent. Positions are parent state in
 * Wayland, so the parent redraws (and commits) after a dialog opens or moves. A popup is
 * placed by a positioner that mirrors the same rule: the anchor rect is the parent's bounds,
 * the anchor and gravity edges come from the window gravity and the offset from
 * {@code x}/{@code y}; the compositor may slide it to keep it on screen. A popup grabs the
 * seat when it is focusable, touchable and touch-modal. Content size, attribute or parent size
 * changes re-measure and re-place the window. Without a display, or while the parent has no
 * surface, the window is laid out and drawn into a display list only, and {@link #drawAll}
 * composites it into the Activity's headless snapshot at the same place. xdg-shell wants a
 * parent mapped before its children, so a surface opens only once its parent has a frame on
 * screen (a dialog shown in {@code onCreate} waits for the Activity's first frame).
 *
 * <p>A dialog's dim ({@code FLAG_DIM_BEHIND}) is drawn by the windows below it, each a black
 * scrim over its own frame ({@code ViewRoot.setDimAmount}): the parent's surface already
 * covers the whole parent, so no extra scrim surface is needed. Touch-modality and key focus
 * are the window manager's ({@code WindowManagerGlobal}): presses on the parent outside a
 * touch-modal dialog reach the dialog as {@code ACTION_OUTSIDE}, and keys and the input
 * method, which the compositor sends to the toplevel, go to the topmost focusable window.
 *
 * <p>Popups, toasts and dialogs get AOSP's surface insets
 * ({@code WindowManager.LayoutParams.surfaceInsets}): the root's Z, twice, on every side
 * (ViewRootImpl.setView), or what the window set itself (PopupWindow: its background's
 * elevation; {@code Window.setElevation}). The surface is that much larger than the content,
 * which is drawn offset by the insets so an elevation shadow around it is not cut off: a
 * dialog's decor has the theme's {@code windowElevation} (16 dp for Material dialogs), and its
 * root draws that shadow into the insets ({@code ViewRoot}). The content is placed as without
 * insets (a popup's window geometry, a dialog's frame), and it is the input region, so the
 * pointer goes through the shadow to the window below; input is surface-local minus the
 * insets. No opaque region is set (the content may have rounded or translucent edges).
 * Overlays get no insets.
 *
 * <p>A popup's {@code xdg_popup} stacks above everything in its toplevel, which is Android's
 * order only while no later window covers it: Android stacks a sub-window just above its
 * parent window, below an application window (a dialog) opened later or opened on a window
 * above its parent's ({@code WindowManagerGlobal} decides, {@link #setStacking}). A popup so
 * covered is a subsurface of its parent window as a dialog is (opened again as one when it
 * becomes covered, and so are the windows on top of it), placed below the covering dialog
 * among the parent's subsurfaces; it keeps its frame, gets no grab (the dialog above it has
 * the focus) and stays a subsurface until it closes.
 *
 * <p>The compositor closing a popup (popup_done) runs the close action the window manager
 * supplies (an outside touch); losing the connection closes every window (Back for a dialog).
 *
 * <p>An overlay ("display over other apps": {@code TYPE_APPLICATION_OVERLAY} and the
 * deprecated system alert types) is a desktop window of its own: an undecorated toplevel of
 * its measured content size (Rust {@code display/overlay.rs}), opened without any Activity
 * window, connecting to the display first if the app has no window yet (a service's), and
 * kept when the Activity windows close: while one is shown the app's process stays
 * ({@link Window#afterOverlays}). The compositor places it ({@code x}/{@code y} only place it
 * in the headless snapshot and for the app's own idea of its screen position); when the app
 * moves it past touch slop ({@code x}/{@code y}) during a press on it, the app is dragging
 * it, and the drag is handed to the compositor's interactive move (the app's gesture is
 * cancelled); a smaller move is the app animating it, and the press stays the app's. A size
 * the compositor gives it (the user resized it from its edges) becomes the size in its
 * attributes. Without {@code FLAG_NOT_TOUCHABLE} it takes input over its whole surface,
 * with it none. A window that takes no touches and fills the screen both ways is a
 * screen-wide decoration (a dim, a drop target shown during a drag) that a desktop window
 * can't be: it is laid out and drawn headless only. The compositor closing an overlay hides
 * it, as Android's window manager hides the overlays of an app whose permission was taken
 * back: the app's views stay attached, and it removes them itself.
 */
public final class SubWindow extends Surface {
    public static final int POPUP = 0;
    public static final int DIALOG = 1;
    public static final int TOAST = 2;
    public static final int OVERLAY = 3;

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
    /** The surface is a subsurface: a dialog's, or a covered popup's ({@link #setStacking}). */
    private boolean mSubsurface;
    /** The sibling subsurface this one goes directly below; null for on top. */
    private SubWindow mBelow;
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
    /** Surface insets around the content, px; empty for overlays. */
    private final Rect mInsets = new Rect();
    /** An overlay's position from its attributes, to see an app drag it. */
    private int mX;
    private int mY;
    /**
     * The app moved an overlay during the press held on it, from {@link #mDragX},
     * {@link #mDragY}; a move past touch slop from there is a drag.
     * shortcut: cleared by the next attribute change without a press, so a press that moved
     * the window less than slop and a next press with no change between share the start;
     * track the press itself in Input if that ever matters.
     */
    private boolean mDragStarted;
    private int mDragX;
    private int mDragY;
    /** An overlay's or dialog's surface takes input. */
    private boolean mInputOn;
    /** A dialog takes touches (the window manager's {@link #setTouchable}). */
    private boolean mTouchable = true;
    /** An overlay that can't be shown said so. */
    private boolean mLoggedHeadless;
    /** An overlay's size from the compositor's last configure, px; 0 until the first. */
    private int mConfiguredWidth;
    private int mConfiguredHeight;
    /** Another process's toplevel an overlay is a child of (xdg-foreign handle), or null. */
    private String mForeignParent;
    private boolean mForeignModal;

    /**
     * A surface for {@code root}, on top of {@code parent}; {@code onClose} runs when the
     * compositor closes it. Call {@link #attach} to start drawing into it.
     */
    public SubWindow(ViewRoot root, ViewRoot parent, int kind, WindowManager.LayoutParams params,
            Runnable onClose) {
        mRoot = root;
        mParent = parent;
        mKind = kind;
        mParams = params;
        mOnClose = onClose;
        mX = params.x;
        mY = params.y;
        mSubsurface = kind == DIALOG;
    }

    /** Makes this the root's frame sink; the surface opens after its first measure. */
    public void attach() {
        if (mKind != OVERLAY) {
            // AOSP ViewRootImpl.setView: insets for the root's Z unless set by the window.
            if (!mParams.hasManualSurfaceInsets) {
                mParams.setSurfaceInsets(mRoot.getView(), false, true);
            }
            mInsets.set(mParams.surfaceInsets);
        }
        sOpen.add(this);
        if (mKind == OVERLAY) {
            // The process may have closed its last window and stayed (it hosts a service):
            // its frames were stopped then, and this window needs them to open.
            droiduin.view.Frames.resume();
        }
        mRoot.setFrameSink(this);
        // The first traversal attaches the views before measuring them, and they may ask for
        // their screen location then (AOSP knows the frame from addView on): place the
        // window with the size known so far, exact for top-left gravity.
        computeFrame();
    }

    /**
     * New attributes from {@code updateViewLayout}, or the parent was resized: moves the window
     * if its place changed.
     */
    public void setParams(WindowManager.LayoutParams params) {
        mParams = params;
        // ponytail: new insets apply only before the surface opens (they would need a new
        // input region); AOSP changes them only for manual insets (PhoneWindow.setElevation).
        if (mKind != OVERLAY && mId < 0 && !params.preservePreviousSurfaceInsets) {
            mInsets.set(params.surfaceInsets);
        }
        if (mKind == OVERLAY) {
            overlayParams();
        }
        if (mWidth > 0) {
            place();
        } else {
            computeFrame();
        }
    }

    @Override
    int id() {
        return mId;
    }

    /**
     * Whether the window takes touches (no {@code FLAG_NOT_TOUCHABLE}, root view shown): a
     * dialog that doesn't lets the pointer through to the windows below, as Android's input
     * dispatcher skips it. Overlays follow their attributes themselves; a popup's input is
     * set when it opens.
     */
    public void setTouchable(boolean touchable) {
        mTouchable = touchable;
        if (mSubsurface && mId >= 0 && mInputOn != touchable) {
            mInputOn = touchable;
            if (!touchable && mInput.pressed()) {
                mInput.cancel(mRoot);
            }
            Bridge.setDialogInput(mId, touchable);
        }
    }

    /**
     * The window manager's stacking for a popup: {@code covered} when a later window is above
     * it in Android's order (see the class comment), then {@code below} is the sibling (a
     * subsurface of the same parent) it goes directly below, or null.
     */
    public void setStacking(boolean covered, SubWindow below) {
        if (mKind != POPUP || mClosed || (!covered && !mSubsurface)) {
            return;
        }
        mBelow = below;
        if (!mSubsurface) {
            mSubsurface = true;
            if (mId >= 0) {
                // The windows on top of it are re-opened on the new surface (opened()).
                closeTree();
                if (mWidth > 0) {
                    open();
                    mRoot.invalidate();
                }
            }
        } else {
            restack();
        }
    }

    /** Puts the subsurface below {@link #mBelow} (parent state: the parent commits it). */
    private void restack() {
        if (mSubsurface && mId >= 0 && mBelow != null && mBelow.mId >= 0
                && mBelow.mParent == mParent) {
            Bridge.placeBelow(mId, mBelow.mId);
            mParent.invalidate();
        }
    }

    /**
     * Closes the surface and those of the windows on top of it (destroying a native window
     * destroys its children), to be opened again.
     */
    private void closeTree() {
        for (int i = 0; i < sOpen.size(); i++) {
            final SubWindow w = sOpen.get(i);
            if (w.mParent == mRoot && w.mId >= 0) {
                w.closeTree();
            }
        }
        closeSurface();
        mapped = false;
        mConfigured = false;
        mDrawnUnconfigured = false;
    }

    /**
     * Makes an overlay a child ({@code modal}: a modal one) of the toplevel another process
     * exported as {@code handle} ({@code Window.exportedHandle}), or of none (null): the
     * compositor places it over that window. Set before the overlay opens, it ties it before
     * its first frame. Nothing on compositors that can't tie windows of different processes.
     */
    public void setForeignParent(String handle, boolean modal) {
        mForeignParent = handle;
        mForeignModal = modal;
        if (mKind == OVERLAY && mId >= 0) {
            Bridge.setForeignParent(mId, handle, modal);
        }
    }

    /** Whether this is an overlay window, a desktop window of its own. */
    public boolean isOverlay() {
        return mKind == OVERLAY;
    }

    /** Destroys the surface; the root stops drawing into it. */
    public void destroy() {
        sOpen.remove(this);
        mHandler.removeCallbacks(mOpenRetry);
        mInput.reset();
        mClosed = true;
        closeSurface();
        if (mKind == OVERLAY) {
            overlayGone();
        }
    }

    private void closeSurface() {
        if (mId >= 0) {
            Bridge.destroy(mId);
            mId = -1;
        }
        if (mCallbackPending) {
            mCallbackPending = false;
            Window.subCallbackDone(false);
        }
    }

    // ---- overlays ----

    /** Whether an overlay is shown, or will be once measured. */
    private boolean overlayShown() {
        return mKind == OVERLAY && !mClosed && showable() && Bridge.connected();
    }

    /** Whether any overlay window is shown, or will be once measured. */
    static boolean anyOverlayShown() {
        for (SubWindow w : sOpen) {
            if (w.overlayShown()) {
                return true;
            }
        }
        return false;
    }

    /**
     * Connects for overlay windows of a process without an Activity window (a service's) and
     * gives {@code res} the density they will open at, so views inflated and measured before
     * an overlay opens are at the display's density; the process's metrics are otherwise the
     * 160 dpi default (see {@link #syncDensity}). Main thread only (the connection is the
     * main Looper's); nothing on other threads.
     */
    public static void prepareOverlayDisplay(android.content.res.Resources res) {
        if (Looper.myLooper() == Looper.getMainLooper() && Bridge.connectForOverlay()) {
            syncDensity(res, Bridge.initialDensity());
        }
    }

    /**
     * Gives {@code res} display density {@code density} (snapped to a standard
     * {@code densityDpi} as {@code Window.onConfigure} does) while no Activity window owns the
     * app's metrics; the display keeps its size in dp. Whether the density changed.
     */
    private static boolean syncDensity(android.content.res.Resources res, float density) {
        if (Window.hasMain() || density <= 0) {
            return false;
        }
        final int dpi = Math.round(android.util.DisplayMetrics.DENSITY_DEFAULT * density);
        final android.util.DisplayMetrics old = res.getDisplayMetrics();
        if (dpi == old.densityDpi) {
            return false;
        }
        final float scale = dpi * android.util.DisplayMetrics.DENSITY_DEFAULT_SCALE / old.density;
        Window.setMetrics(res, Math.max(1, Math.round(old.widthPixels * scale)),
                Math.max(1, Math.round(old.heightPixels * scale)), dpi);
        return true;
    }

    /**
     * An overlay's display density is {@code density}: when that changes the app's metrics
     * (no Activity window owns them), the views hear of the new configuration, as Android's
     * windows do of a density change, and the window is measured again (its surface takes
     * the new content size, {@link #place}).
     */
    private void overlayDensity(float density) {
        final android.view.View view = mRoot.getView();
        if (syncDensity(view.getResources(), density)) {
            view.dispatchConfigurationChanged(view.getResources().getConfiguration());
            view.requestLayout();
        }
    }

    /** An overlay closed or was hidden: if it was the last, the app may end. */
    private static void overlayGone() {
        if (!anyOverlayShown()) {
            Window.overlaysGone();
        }
    }

    /**
     * Whether an overlay can be a desktop window: not one that takes no touches and fills
     * the screen both ways (see the class comment).
     */
    private boolean showable() {
        return (mParams.flags & WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) == 0
                || mParams.width != WindowManager.LayoutParams.MATCH_PARENT
                || mParams.height != WindowManager.LayoutParams.MATCH_PARENT;
    }

    private boolean touchable() {
        return (mParams.flags & WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) == 0;
    }

    /**
     * New attributes of an overlay: a move during a press is the app dragging it, which the
     * compositor's interactive move takes over; touchability changes its input region; a
     * window that can no longer be shown closes its surface (and one that now can opens it,
     * in {@link #place}).
     */
    private void overlayParams() {
        final int oldX = mX;
        final int oldY = mY;
        mX = mParams.x;
        mY = mParams.y;
        if (mId < 0) {
            return;
        }
        if (!showable()) {
            closeSurface();
            overlayGone();
            return;
        }
        if (!mInput.pressed()) {
            mDragStarted = false;
        } else if (mX != oldX || mY != oldY) {
            if (!mDragStarted) {
                mDragStarted = true;
                mDragX = oldX;
                mDragY = oldY;
            }
            // Within touch slop it is the app animating the window under the press (a chat
            // head bouncing), not a drag: the press stays the app's (a tap still clicks).
            final int slop = android.view.ViewConfiguration.get(mRoot.getView().getContext())
                    .getScaledTouchSlop();
            final long dx = mX - mDragX;
            final long dy = mY - mDragY;
            if (dx * dx + dy * dy > (long) slop * slop) {
                mDragStarted = false;
                mInput.cancel(mRoot);
                Bridge.moveOverlay(mId);
            }
        }
        if (touchable() != mInputOn) {
            mInputOn = touchable();
            Bridge.setOverlayInput(mId, mInputOn);
        }
    }

    /**
     * The compositor sized an overlay: when that is not the size the app asked for (the user
     * resized it, or the desktop holds it at another size), the window's attributes take it,
     * as the window manager reports a window's size, so the app keeps it when it next
     * updates them (an app that resizes its window itself starts from there, and one that
     * saves its size saves this one). Only exact sizes are replaced: a wrapping or matching
     * side lays out at the configured size anyway. A px of difference is rounding through
     * the logical size.
     */
    private void overlayConfigured(int width, int height) {
        mConfiguredWidth = width;
        mConfiguredHeight = height;
        if (mWidth == 0 || (Math.abs(width - mWidth) <= 1 && Math.abs(height - mHeight) <= 1)) {
            return;
        }
        mWidth = width;
        mHeight = height;
        if (mParams.width >= 0) {
            mParams.width = width;
        }
        if (mParams.height >= 0) {
            mParams.height = height;
        }
        computeFrame();
    }

    /** The overlay's title: its attributes', else the app's label. */
    private String overlayTitle() {
        final CharSequence title = mParams.getTitle();
        if (title != null && title.length() > 0) {
            return title.toString();
        }
        final android.content.Context context = mRoot.getView().getContext();
        return String.valueOf(context.getApplicationInfo()
                .loadLabel(context.getPackageManager()));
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

    /**
     * Computes the frame in the parent, as Android's window manager does, and opens, moves or
     * resizes the surface to match. A dialog stays inside the parent: its size is at most the
     * parent's, and it is moved in when its place sticks out.
     */
    private void place() {
        final Rect old = new Rect(mFrame);
        computeFrame();
        if (mClosed) {
            return;
        }
        if (mId < 0) {
            open();
        } else if (mKind == OVERLAY) {
            if ((old.width() != mFrame.width() || old.height() != mFrame.height())
                    && (mWidth != mConfiguredWidth || mHeight != mConfiguredHeight)) {
                Bridge.resizeOverlay(mId, mWidth, mHeight);
            }
        } else if (old.equals(mFrame)) {
            return;
        } else if (mSubsurface) {
            Bridge.placeDialog(mId, mFrame);
            mParent.invalidate(); // commits the new position
        } else {
            Bridge.reposition(mId, mPlace, mWidth, mHeight);
        }
    }

    /** The frame in the parent and the positioner, from the attributes and content size. */
    private void computeFrame() {
        final android.util.DisplayMetrics screen = mKind == OVERLAY
                ? mRoot.getView().getResources().getDisplayMetrics() : null;
        int pw = screen != null ? screen.widthPixels
                : mParent != null ? mParent.getWidth() : mWidth;
        int ph = screen != null ? screen.heightPixels
                : mParent != null ? mParent.getHeight() : mHeight;
        // A sub-window type (a popup, a panel) goes in its parent window's frame, which for a
        // wrapped Activity window (a dialog-themed one) is a part of its surface; other types
        // go in the task's bounds.
        int ox = 0;
        int oy = 0;
        if (mParent != null && mParams.type >= WindowManager.LayoutParams.FIRST_SUB_WINDOW
                && mParams.type <= WindowManager.LayoutParams.LAST_SUB_WINDOW
                && (mParent.getFrameLeft() | mParent.getFrameTop()) != 0) {
            ox = mParent.getFrameLeft();
            oy = mParent.getFrameTop();
            pw = mParent.getView().getWidth();
            ph = mParent.getView().getHeight();
        }
        int gravity = mParams.gravity;
        if (gravity == 0) {
            gravity = mKind == DIALOG ? Gravity.CENTER : Gravity.TOP | Gravity.LEFT;
        }
        gravity = Gravity.getAbsoluteGravity(gravity, android.view.View.LAYOUT_DIRECTION_LTR);
        final Rect parent = new Rect(ox, oy, ox + pw, oy + ph);
        final boolean dialog = mKind == DIALOG;
        Gravity.apply(gravity, dialog ? Math.min(mWidth, pw) : mWidth,
                dialog ? Math.min(mHeight, ph) : mHeight, parent, mParams.x, mParams.y, mFrame);
        if (dialog) {
            Gravity.applyDisplay(gravity, parent, mFrame);
        }
        placement(gravity, mParams.x, mParams.y, pw, ph, mPlace);
        mPlace[0] = ox;
        mPlace[1] = oy;
        updateWindowPosition();
    }

    private void open() {
        if (mKind == OVERLAY) {
            if (!showable()) {
                if (!mLoggedHeadless && android.util.Log.DIAGNOSTICS) {
                    mLoggedHeadless = true;
                    android.util.Log.i("SubWindow", "Overlay window filling the screen without"
                            + " input: drawn headless only");
                }
                return;
            }
            if (!Bridge.connectForOverlay()) {
                return; // drawn headless only
            }
            overlayDensity(Bridge.initialDensity());
            final android.content.Context context = mRoot.getView().getContext();
            mInputOn = touchable();
            mId = Bridge.createOverlay(this, overlayTitle(), context.getPackageName(), mWidth,
                    mHeight, mInputOn);
            // Before its first buffer, so the compositor maps it over the foreign parent.
            if (mId >= 0 && mForeignParent != null) {
                Bridge.setForeignParent(mId, mForeignParent, mForeignModal);
            }
            opened();
            return;
        }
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
        if (mSubsurface) {
            mId = Bridge.createDialog(this, parentId, mFrame, mInsets);
            mInputOn = true;
            if (mId >= 0 && !mTouchable) {
                mInputOn = false;
                Bridge.setDialogInput(mId, false);
            }
            restack();
            mParent.invalidate(); // a new subsurface shows with the parent's next commit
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
        opened();
    }

    private void opened() {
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

    /** Tells the root (and the roots of the windows on top of it) where it now is. */
    private void updateWindowPosition() {
        mRoot.setWindowPosition(absoluteLeft(), absoluteTop());
        for (int i = 0; i < sOpen.size(); i++) {
            final SubWindow w = sOpen.get(i);
            if (w.mParent == mRoot) {
                w.updateWindowPosition();
            }
        }
    }

    // ---- Surface ----

    @Override
    void onConfigure(int width, int height, float density) {
        mConfigured = true;
        if (mKind == OVERLAY) {
            // The scale the compositor gave may not be the one guessed when it opened.
            overlayDensity(density);
            overlayConfigured(width, height);
        }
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
        if (mKind == OVERLAY) {
            // Hidden (see the class comment); the app keeps its views.
            android.util.Log.i("SubWindow", "Overlay window closed (the user, or the display went away); hidden");
            mClosed = true;
            closeSurface();
            overlayGone();
            return;
        }
        if (!mSubsurface && mId >= 0) {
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

    @Override
    String describe() {
        final String kind = mKind == POPUP ? "popup" : mKind == DIALOG ? "dialog"
                : mKind == TOAST ? "toast" : "overlay";
        return kind + (mSubsurface ? " (subsurface)" : "") + " type " + mParams.type + " \""
                + mParams.getTitle() + "\"";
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
        // The display owns the picture from here, even if the submit fails. Frames wait for
        // the callback of a mapped window only: a new dialog's subsurface shows with its
        // parent's next commit, and the parent may not draw meanwhile (a pre-draw listener
        // holding a splash screen), which needs frames to run.
        if (Bridge.submit(mId, mList.recordPicture()) && mapped && !mCallbackPending) {
            mCallbackPending = true;
            Window.subSubmitted();
        }
    }
}
