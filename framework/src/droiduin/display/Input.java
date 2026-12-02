package droiduin.display;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.ViewConfiguration;

import droiduin.view.Frames;
import droiduin.view.ViewRoot;

/**
 * Turns one window's Wayland pointer and touch input into {@link MotionEvent}s for its
 * {@link ViewRoot}, stamped with the compositor's event times (on the
 * {@link SystemClock#uptimeMillis} clock), as Android stamps them with the input device's: a
 * late main thread doesn't stretch the gaps between moves, which velocity (flings) reads.
 * Events Droiduin makes itself (the end of a wheel burst, a cancel) take the time
 * they are made. Pointer motions are batched as Android's input consumer batches them: the
 * motions since the last frame become one MOVE (or HOVER_MOVE) with the earlier ones as its
 * history, dispatched at the start of the next frame (its input phase, AOSP's
 * {@code CALLBACK_INPUT}); any other event dispatches a waiting batch first. A fast mouse
 * (500 Hz) used to cost a dispatch through the whole tree per motion: one per frame cut the
 * main thread's time in a Compose list's drags by 20-30% (Read You, release, interleaved runs).
 * A window whose views asked for unbatched input ({@code View.requestUnbufferedDispatch}:
 * games, drawing apps, Flutter) gets each motion as it arrives instead
 * ({@link ViewRoot#unbufferedDispatch}).
 *
 * <ul>
 *   <li>Pointer: as Android's cursor input mapper, the first pressed button starts a
 *       touch-like gesture (DOWN, MOVE while any button is held, UP when the last one is
 *       released) from {@code SOURCE_MOUSE} with the button state, so a secondary press
 *       reaches {@code View.performButtonActionOnTouchDown} (context menu). A gesture started
 *       by the primary button has {@code TOOL_TYPE_FINGER}, as ChromeOS gives phone apps touch
 *       semantics for a mouse: Compose's scrollables ({@code LazyRow}, {@code
 *       horizontalScroll}) ignore drags by a mouse tool type, and with no touchscreen a drag
 *       is the only way to move a horizontal list. Such a gesture also reports no buttons
 *       held: newer Compose ({@code MotionEventAdapter}) takes a finger from a mouse source
 *       with a button state for a touchpad click-drag, a mouse pointer type, and its
 *       scrollables and pagers never drag for one; with no buttons it is the fake finger
 *       Android's touchpad gestures send, a touch pointer. The source stays
 *       {@code SOURCE_MOUSE}, so View text still selects by drag (Editor keys on the source);
 *       other buttons start {@code TOOL_TYPE_MOUSE} gestures with their button state. Each
 *       press is also an ACTION_BUTTON_PRESS after the DOWN, each release an
 *       ACTION_BUTTON_RELEASE before the UP, with the action button, through the generic
 *       motion dispatch: engines that draw their own UI on a SurfaceView (Roblox) ignore a
 *       mouse's DOWN/UP and click on these. With the app's Touch input switch on
 *       ({@link Bridge#touchInput}, read as the pointer enters and at each press), the primary
 *       button is a finger instead: its press, drags and release go the touch path below as
 *       one more touch point (DOWN, MOVE, UP or CANCEL from {@code SOURCE_TOUCHSCREEN}, no
 *       BUTTON_PRESS/RELEASE), and the pointer never hovers, so engines that pick input by
 *       source take it for taps; other buttons press only while the finger is up. Without a
 *       button held the pointer hovers: HOVER_ENTER, HOVER_MOVE and HOVER_EXIT go through the
 *       window's generic motion dispatch, and, as Android's input dispatcher does, a press
 *       exits the hover and a release enters it again. The wheel scrolls as ACTION_SCROLL at
 *       the pointer, AXIS_VSCROLL / AXIS_HSCROLL in detents (positive: up, right); smooth
 *       non-touchpad scroll px are converted with the scaled scroll factor. With Shift held a
 *       vertical wheel scrolls horizontally (down: right), as desktop toolkits do, and the
 *       event drops Shift so views that swap axes themselves don't swap it back.
 *       Compose ends a wheel scroll without a fling ({@code ScrollingLogic.onScrollStopped}
 *       skips it for a wheel), so nested scroll parents never see {@code onPreFling}, the
 *       only place a pull-to-refresh ({@code Modifier.pullRefresh}, Material3
 *       {@code PullToRefreshBox}) releases: a wheel up at a list's top would leave its
 *       indicator pulled out for good. So once a wheel burst has been still for
 *       {@link #WHEEL_END_MS}, a Compose view that is the innermost view under the wheel
 *       position (a {@code androidx.compose.ui.platform} class) gets a touchpad swipe with
 *       no motion, DOWN and UP, which Compose takes as a pan that ends and so flings with no
 *       velocity. It goes to that view only: to a View it would be a tap.
 *   <li>Touchpad scroll (finger or continuous axis source): as Android 14+'s gesture
 *       converter, a fake finger at the cursor: DOWN, MOVE per axis frame, UP on the axis
 *       stop (the fingers lift, so lists fling), from {@code SOURCE_MOUSE} with
 *       {@code TOOL_TYPE_FINGER}, {@code CLASSIFICATION_TWO_FINGER_SWIPE} and
 *       {@code AXIS_GESTURE_SCROLL_X/Y_DISTANCE}; the finger moves against the scroll (the
 *       compositor already applied natural scrolling), the cursor stays, and the hover exits
 *       for the gesture. Any other pointer event ends it. Unlike Android, a window that does
 *       not take the DOWN gets ACTION_SCROLL instead, so views that only handle generic
 *       motion still scroll. A swipe toward the left edge where nothing scrolls further left
 *       is Back instead ({@link BackSwipe}): {@link #scroll} returns true when it ends.
 *   <li>Captured pointer ({@link ViewRoot#hasPointerCapture}), as Android's cursor input
 *       mapper in pointer-capture mode: from {@code SOURCE_MOUSE_RELATIVE} with
 *       {@code TOOL_TYPE_MOUSE}, to the focused view ({@link ViewRoot#dispatchCapturedPointer}).
 *       Motion is MOVE (held buttons or not) with the device's unaccelerated deltas as X/Y and
 *       AXIS_RELATIVE_X/Y; a press is DOWN (the first held button) then BUTTON_PRESS, a release
 *       BUTTON_RELEASE then UP (the last one); the wheel is ACTION_SCROLL at 0, 0. Each motion
 *       is dispatched as it arrives: games sum the deltas of every event, and few read a
 *       batch's history. A gesture held when capture begins or ends is cancelled.
 *   <li>Touch: multi-pointer DOWN, POINTER_DOWN, MOVE, POINTER_UP, UP and CANCEL from
 *       {@code SOURCE_TOUCHSCREEN}; Android pointer ids are the lowest free ones. Keys bound
 *       to points of the window are touch points too ({@link KeyTaps}). As Android's
 *       touch input mapper sends one MOVE per sync carrying every pointer, the motions of one
 *       Wayland touch frame are one sample: the toolkit replays a frame's events back to back
 *       but drops the frame event itself, and they share the frame's time, so the motions
 *       with the same time are one sample. Samples go into the frame's motion batch like
 *       pointer motions; for a window that asked for unbatched input each sample is
 *       dispatched once its frame is complete (after this round of display events).
 * </ul>
 *
 * <p>Keys are the seat's, not a window's: {@link Keyboard}. Game controllers' joystick motions
 * come here for the focused window ({@link #joystick}).
 */
final class Input {
    private static final int MAX_POINTERS = 10;
    private static final int BTN_LEFT = 0x110;

    private final MotionEvent.PointerProperties[] mProps =
            new MotionEvent.PointerProperties[MAX_POINTERS];
    private final MotionEvent.PointerCoords[] mCoords =
            new MotionEvent.PointerCoords[MAX_POINTERS];
    private final Handler mHandler = new Handler(Looper.myLooper());
    private int mMetaState;
    /** The time of the event being handled, {@link SystemClock#uptimeMillis} clock. */
    private long mEventTime;
    /** A pointer motion batch waiting for the next frame, and where it goes. */
    private MotionEvent mBatch;
    private ViewRoot mBatchRoot;
    /** {@link #flushMotion}, posted to the frame's input phase while a batch waits. */
    private final Runnable mFlushBatch = this::flushMotion;
    private boolean mFlushPosted;

    // Pointer.
    private int mButtons;
    private long mPointerDownTime;
    /** The gesture's tool type: finger for a primary-button gesture, else mouse. */
    private int mPointerTool;
    /** Where the pointer's last press or drag event was, px in the window. */
    private float mPointerX;
    private float mPointerY;
    private boolean mHovering;
    /** The primary button is a finger: the app's Touch input switch (class comment). */
    private boolean mTouchMode;
    /** The primary button is held as a finger, touch point {@link #FINGER_ID}. */
    private boolean mFinger;
    /** The finger's touch id, which no Wayland touch point has. */
    private static final int FINGER_ID = Integer.MIN_VALUE;

    // Touchpad scroll: none, a fake finger, or ACTION_SCROLL (the window ignored the DOWN).
    private static final int SWIPE_NONE = 0;
    private static final int SWIPE_TOUCH = 1;
    private static final int SWIPE_SCROLL = 2;
    /** AOSP's hidden {@code MotionEvent.FLAG_IS_GENERATED_GESTURE}. */
    private static final int FLAG_IS_GENERATED_GESTURE = 0x8;
    private int mSwipe;
    private long mSwipeDownTime;
    private float mSwipeX;
    private float mSwipeY;
    private float mCursorX;
    private float mCursorY;
    /** Decides whether a touchpad swipe is Back; made with the first swipe. */
    private BackSwipe mBackSwipe;

    // Wheel: where the last burst scrolled, until it ends.
    /** Compose animates a wheel step for up to ~150 ms: end the burst after that. */
    private static final long WHEEL_END_MS = 300;
    private ViewRoot mWheelRoot;
    private float mWheelX;
    private float mWheelY;
    private final float[] mWheelAt = new float[2];
    private final float[] mScrollAxes = new float[2];
    private final Runnable mWheelEnd = this::endWheel;

    // Touch points in down order: Wayland id, Android id, position.
    private final int[] mTouchIds = new int[MAX_POINTERS];
    private final int[] mTouchPointerIds = new int[MAX_POINTERS];
    private final float[] mTouchX = new float[MAX_POINTERS];
    private final float[] mTouchY = new float[MAX_POINTERS];
    private int mTouchCount;
    private long mTouchDownTime;
    /** Touch points moved at {@link #mTouchMoveTime}: a sample not yet in {@link #mBatch}. */
    private boolean mTouchMoved;
    private long mTouchMoveTime;
    private ViewRoot mTouchRoot;

    /** D-pad keys from unhandled joystick motions; made at the first one. */
    private SyntheticJoystick mJoystick;

    Input() {
        for (int i = 0; i < MAX_POINTERS; i++) {
            mProps[i] = new MotionEvent.PointerProperties();
            mCoords[i] = new MotionEvent.PointerCoords();
        }
    }

    /**
     * Forgets pressed buttons and touches and ends the window's key repeat
     * ({@link Keyboard#reset}): focus loss, close.
     */
    void reset() {
        if (mBatch != null) {
            mBatch.recycle();
            mBatch = null;
            mBatchRoot = null;
        }
        mTouchMoved = false;
        mTouchRoot = null;
        unpostFlush();
        Keyboard.reset(this);
        mButtons = 0;
        mHovering = false;
        mFinger = false;
        mSwipe = SWIPE_NONE;
        if (mBackSwipe != null) {
            mBackSwipe.end();
        }
        mTouchCount = 0;
        mHandler.removeCallbacks(mWheelEnd);
        mWheelRoot = null;
        if (mJoystick != null) {
            mJoystick.cancel();
        }
    }

    /**
     * A game controller's joystick motion for the window ({@link Gamepads}), after the
     * pointer motions queued before it: an unhandled one goes on as D-pad keys, a handled one
     * releases those (AOSP's synthetic input stage).
     */
    void joystick(ViewRoot root, MotionEvent ev) {
        flushMotion();
        final boolean handled = root.dispatchGenericMotion(ev);
        if (mJoystick == null) {
            if (handled) {
                return;
            }
            mJoystick = new SyntheticJoystick();
        }
        if (handled) {
            mJoystick.cancel();
        } else {
            mJoystick.process(root, ev);
        }
    }

    /** Releases the D-pad keys joystick motions hold (a game controller went away). */
    void cancelJoystick() {
        if (mJoystick != null) {
            mJoystick.cancel();
        }
    }

    /** Whether a button or a touch is held down on the window. */
    boolean pressed() {
        return mButtons != 0 || mTouchCount > 0;
    }

    /**
     * Cancels the gesture held down ({@code ACTION_CANCEL}): the compositor took it over (an
     * interactive move), and its release never comes here. Then {@link #reset}.
     */
    void cancel(ViewRoot root) {
        flushMotion();
        mEventTime = SystemClock.uptimeMillis();
        if (mButtons != 0) {
            sendPointer(root, MotionEvent.ACTION_CANCEL, mPointerX, mPointerY);
        }
        touch(root, 3, 0, 0, 0, 0);
        reset();
    }

    // ---- pointer ----

    /**
     * Pointer capture of {@code root} is about to begin or end: a gesture held down is
     * cancelled (an uncaptured one) or forgotten (a captured one).
     */
    void captureChanged(ViewRoot root) {
        flushMotion();
        if (mButtons != 0 && !root.hasPointerCapture()) {
            mEventTime = SystemClock.uptimeMillis();
            sendPointer(root, MotionEvent.ACTION_CANCEL, mPointerX, mPointerY);
        }
        if (mFinger) {
            touch(root, 3, 0, 0, 0, 0);
            mFinger = false;
        }
        mButtons = 0;
        mHovering = false;
        mSwipe = SWIPE_NONE;
    }

    /**
     * {@code kind}: 0 enter, 1 leave, 2 motion, 3 button down, 4 button up, 5 captured motion
     * ({@code x}, {@code y}: deltas).
     */
    void pointer(ViewRoot root, int kind, float x, float y, int button, int metaState,
            long time) {
        if (kind != 2) {
            flushMotion();
        }
        if (root == null) {
            return;
        }
        mMetaState = metaState;
        mEventTime = time;
        if (root.hasPointerCapture()) {
            captured(root, kind, x, y, button);
            return;
        }
        if (kind == 5) { // from a capture that ended
            return;
        }
        if (mSwipe != SWIPE_NONE) {
            endSwipe(root, kind == 1 ? MotionEvent.ACTION_CANCEL : MotionEvent.ACTION_UP);
        }
        final boolean dragging = mButtons != 0;
        switch (kind) {
            case 0: // enter
                mTouchMode = Bridge.touchInput();
                if (!dragging && !mFinger) {
                    hover(root, MotionEvent.ACTION_HOVER_ENTER, x, y);
                }
                break;
            case 1: // leave
                if (mHovering) {
                    hover(root, MotionEvent.ACTION_HOVER_EXIT, x, y);
                }
                break;
            case 2: // motion
                if (mFinger) {
                    touch(root, 1, FINGER_ID, x, y, time);
                } else {
                    motion(root, x, y);
                }
                break;
            case 3: { // button down
                final int bit = buttonBit(button);
                if (bit == 0 || (mButtons & bit) != 0 || mFinger) {
                    break;
                }
                if (bit == MotionEvent.BUTTON_PRIMARY && !dragging
                        && (mTouchMode = Bridge.touchInput())) {
                    if (mHovering) {
                        hover(root, MotionEvent.ACTION_HOVER_EXIT, x, y);
                    }
                    mFinger = true;
                    touch(root, 0, FINGER_ID, x, y, time);
                    break;
                }
                mButtons |= bit;
                if (!dragging) {
                    if (mHovering) {
                        hover(root, MotionEvent.ACTION_HOVER_EXIT, x, y);
                    }
                    mPointerDownTime = mEventTime;
                    mPointerTool = bit == MotionEvent.BUTTON_PRIMARY
                            ? MotionEvent.TOOL_TYPE_FINGER : MotionEvent.TOOL_TYPE_MOUSE;
                    sendPointer(root, MotionEvent.ACTION_DOWN, x, y);
                }
                sendButton(root, MotionEvent.ACTION_BUTTON_PRESS, bit, x, y);
                break;
            }
            case 4: { // button up
                final int bit = buttonBit(button);
                if (mFinger && bit == MotionEvent.BUTTON_PRIMARY) {
                    mFinger = false;
                    touch(root, 2, FINGER_ID, x, y, time);
                    break;
                }
                if ((mButtons & bit) == 0) {
                    break;
                }
                mButtons &= ~bit;
                sendButton(root, MotionEvent.ACTION_BUTTON_RELEASE, bit, x, y);
                if (mButtons == 0) {
                    sendPointer(root, MotionEvent.ACTION_UP, x, y);
                    hover(root, MotionEvent.ACTION_HOVER_ENTER, x, y);
                }
                break;
            }
            default:
                break;
        }
    }

    /** A pointer event of a captured window (class comment). */
    private void captured(ViewRoot root, int kind, float dx, float dy, int button) {
        switch (kind) {
            case 5:
                sendCaptured(root, MotionEvent.ACTION_MOVE, 0, dx, dy);
                break;
            case 3: {
                final int bit = buttonBit(button);
                if (bit == 0 || (mButtons & bit) != 0) {
                    break;
                }
                final boolean first = mButtons == 0;
                mButtons |= bit;
                if (first) {
                    mPointerDownTime = mEventTime;
                    sendCaptured(root, MotionEvent.ACTION_DOWN, 0, 0f, 0f);
                }
                sendCaptured(root, MotionEvent.ACTION_BUTTON_PRESS, bit, 0f, 0f);
                break;
            }
            case 4: {
                final int bit = buttonBit(button);
                if ((mButtons & bit) == 0) {
                    break;
                }
                mButtons &= ~bit;
                sendCaptured(root, MotionEvent.ACTION_BUTTON_RELEASE, bit, 0f, 0f);
                if (mButtons == 0) {
                    sendCaptured(root, MotionEvent.ACTION_UP, 0, 0f, 0f);
                }
                break;
            }
            default: // enter, leave, absolute motion: the pointer is locked
                break;
        }
    }

    /** One captured event; {@code dx}/{@code dy} go in X/Y and the relative axes. */
    private void sendCaptured(ViewRoot root, int action, int actionButton, float dx, float dy) {
        fillMouse(dx, dy, mButtons != 0 ? 1f : 0f);
        mCoords[0].setAxisValue(MotionEvent.AXIS_RELATIVE_X, dx);
        mCoords[0].setAxisValue(MotionEvent.AXIS_RELATIVE_Y, dy);
        dispatchCaptured(root, action, actionButton);
    }

    private void dispatchCaptured(ViewRoot root, int action, int actionButton) {
        MotionEvent ev = MotionEvent.obtain(mPointerDownTime, mEventTime, action, 1, mProps,
                mCoords, mMetaState, mButtons, 1f, 1f, 0, 0,
                InputDevice.SOURCE_MOUSE_RELATIVE, 0);
        ev.setActionButton(actionButton);
        try {
            root.dispatchCapturedPointer(ev);
        } finally {
            ev.recycle();
        }
    }

    /**
     * A pointer motion: a MOVE while a button is held, else a HOVER_MOVE, added to
     * {@link #mBatch} for the next frame.
     */
    private void motion(ViewRoot root, float x, float y) {
        final boolean hover = mButtons == 0;
        if (hover && mTouchMode) {
            return;
        }
        if (mTouchMoved || mBatch != null && mBatch.getSource() != InputDevice.SOURCE_MOUSE) {
            flushMotion(); // a touch batch; before mProps/mCoords hold this motion
        }
        if (hover) {
            mHovering = true;
            fillMouse(x, y, 0f);
        } else {
            mPointerX = x;
            mPointerY = y;
            fillMouse(x, y, 1f);
            mProps[0].toolType = mPointerTool;
        }
        if (mBatch != null && mBatchRoot == root) {
            mBatch.addBatch(mEventTime, mCoords, mMetaState);
        } else {
            flushMotion();
            mBatch = MotionEvent.obtain(hover ? mEventTime : mPointerDownTime, mEventTime,
                    hover ? MotionEvent.ACTION_HOVER_MOVE : MotionEvent.ACTION_MOVE, 1, mProps,
                    mCoords, mMetaState, hover ? 0 : gestureButtons(), 1f, 1f, 0, 0,
                    InputDevice.SOURCE_MOUSE, 0);
            mBatchRoot = root;
        }
        if (root.unbufferedDispatch(InputDevice.SOURCE_MOUSE)) {
            flushMotion();
        } else if (!mFlushPosted) {
            mFlushPosted = true;
            Frames.current().post(Frames.CALLBACK_INPUT, mFlushBatch, null, 0);
        }
    }

    private void unpostFlush() {
        if (mFlushPosted) {
            mFlushPosted = false;
            Frames.current().remove(Frames.CALLBACK_INPUT, mFlushBatch, null);
            mHandler.removeCallbacks(mFlushBatch);
        }
    }

    /** Dispatches the motion batch, with a waiting touch sample, if one is waiting. */
    void flushMotion() {
        unpostFlush();
        commitTouchMove();
        dispatchBatch();
    }

    private void dispatchBatch() {
        final MotionEvent ev = mBatch;
        if (ev == null) {
            return;
        }
        final ViewRoot root = mBatchRoot;
        mBatch = null;
        mBatchRoot = null;
        try {
            if (ev.getActionMasked() == MotionEvent.ACTION_HOVER_MOVE) {
                root.dispatchGenericMotion(ev);
            } else {
                root.dispatchTouch(ev);
            }
        } finally {
            ev.recycle();
        }
    }

    /**
     * Sends a hover event; ENTER and EXIT track whether the pointer hovers the window. In
     * touch mode it never starts hovering.
     */
    private void hover(ViewRoot root, int action, float x, float y) {
        if (mTouchMode && action != MotionEvent.ACTION_HOVER_EXIT) {
            return;
        }
        mHovering = action != MotionEvent.ACTION_HOVER_EXIT;
        fillMouse(x, y, 0f);
        dispatchGeneric(root, mEventTime, action, mMetaState);
    }

    /** A scroll; true when it ended a touchpad swipe that is Back ({@link BackSwipe}). */
    boolean scroll(ViewRoot root, float x, float y, float dx, float dy, int stepsX, int stepsY,
            boolean finger, boolean stop, int metaState, long time) {
        flushMotion();
        if (root == null) {
            return false;
        }
        mMetaState = metaState;
        mEventTime = time;
        if (root.hasPointerCapture()) {
            final float[] hv = scrollAxes(root, dx, dy, stepsX, stepsY);
            if (hv[0] != 0f || hv[1] != 0f) {
                fillMouse(0f, 0f, mButtons != 0 ? 1f : 0f);
                mCoords[0].setAxisValue(MotionEvent.AXIS_HSCROLL, hv[0]);
                mCoords[0].setAxisValue(MotionEvent.AXIS_VSCROLL, hv[1]);
                dispatchCaptured(root, MotionEvent.ACTION_SCROLL, 0);
            }
            return false;
        }
        final boolean touchpad = finger && mButtons == 0;
        if (heldBack() && (stop && dx == 0f && dy == 0f || !touchpad)) {
            // Lifted (or another source took over) while held: Back, or nothing.
            return mBackSwipe.end() && stop;
        }
        if (touchpad && (dx != 0f || dy != 0f) && (heldBack() || mSwipe == SWIPE_NONE)) {
            if (!heldBack()) {
                startBackSwipe(root, x, y);
            }
            if (heldBack()) {
                if (mBackSwipe.move(dx, dy) != BackSwipe.APP) {
                    return stop && mBackSwipe.end();
                }
                // Decided for the app: everything held back so far, at once.
                dx = mBackSwipe.heldX();
                dy = mBackSwipe.heldY();
            }
        }
        if (touchpad || stop && mSwipe != SWIPE_NONE) {
            swipe(root, x, y, dx, dy, stop);
            return false;
        }
        if (mSwipe != SWIPE_NONE) {
            endSwipe(root, MotionEvent.ACTION_UP);
        }
        genericScroll(root, x, y, dx, dy, stepsX, stepsY,
                !finger && (mMetaState & KeyEvent.META_SHIFT_ON) != 0);
        if (!finger) {
            mWheelRoot = root;
            mWheelX = x;
            mWheelY = y;
            mHandler.removeCallbacks(mWheelEnd);
            mHandler.postDelayed(mWheelEnd, WHEEL_END_MS);
        }
        return false;
    }

    /** A wheel burst ended: a Compose view under it gets an empty swipe (class comment). */
    private void endWheel() {
        final ViewRoot root = mWheelRoot;
        mWheelRoot = null;
        if (root == null || !root.getView().isAttachedToWindow() || mButtons != 0
                || mSwipe != SWIPE_NONE || mTouchCount != 0) {
            return;
        }
        final android.view.View target = composeViewAt(root.getView(), mWheelX, mWheelY,
                mWheelAt);
        if (target == null) {
            return;
        }
        mSwipeX = mWheelAt[0];
        mSwipeY = mWheelAt[1];
        mEventTime = SystemClock.uptimeMillis();
        mSwipeDownTime = mEventTime;
        sendSwipe(target, MotionEvent.ACTION_DOWN, 0f, 0f);
        sendSwipe(target, MotionEvent.ACTION_UP, 0f, 0f);
    }

    /**
     * The outermost view of the Compose views ({@code androidx.compose.ui.platform} classes,
     * e.g. ComposeView over AndroidComposeView) that end the chain of views under
     * ({@code x}, {@code y}), with the point in its coordinates in {@code at}; null when the
     * innermost view there is not one of them (e.g. a View hosted through AndroidView).
     */
    private static android.view.View composeViewAt(android.view.View v, float x, float y,
            float[] at) {
        final float[] p = {x, y};
        android.view.View compose = null;
        for (; v != null; v = childAt(v, p)) {
            if (!isCompose(v)) {
                compose = null;
            } else if (compose == null) {
                compose = v;
                at[0] = p[0];
                at[1] = p[1];
            }
        }
        return compose;
    }

    /**
     * The topmost visible child of {@code v} (if a ViewGroup) under the point {@code p},
     * which becomes the point in the child's coordinates; null if none.
     */
    private static android.view.View childAt(android.view.View v, float[] p) {
        if (!(v instanceof android.view.ViewGroup g)) {
            return null;
        }
        for (int i = g.getChildCount() - 1; i >= 0; i--) {
            android.view.View c = g.getChildAt(i);
            float cx = p[0] + g.getScrollX() - c.getLeft() - c.getTranslationX();
            float cy = p[1] + g.getScrollY() - c.getTop() - c.getTranslationY();
            if (c.getVisibility() == android.view.View.VISIBLE && cx >= 0 && cy >= 0
                    && cx < c.getWidth() && cy < c.getHeight()) {
                p[0] = cx;
                p[1] = cy;
                return c;
            }
        }
        return null;
    }

    private static boolean isCompose(android.view.View v) {
        for (Class<?> c = v.getClass(); c != android.view.View.class; c = c.getSuperclass()) {
            if (c.getName().startsWith("androidx.compose.ui.platform.")) {
                return true;
            }
        }
        return false;
    }

    private boolean heldBack() {
        return mBackSwipe != null && mBackSwipe.state() != BackSwipe.APP;
    }

    /** A touchpad swipe starts: the Back decision looks at what is under the pointer. */
    private void startBackSwipe(ViewRoot root, float x, float y) {
        if (mBackSwipe == null) {
            mBackSwipe = new BackSwipe(root.getView().getResources().getDisplayMetrics().density);
        }
        mBackSwipe.start(BackKeys.swipe(), canScrollLeft(root.getView(), x, y));
    }

    /** Whether the topmost views under ({@code x}, {@code y}) can scroll toward the left. */
    private static boolean canScrollLeft(android.view.View v, float x, float y) {
        final float[] p = {x, y};
        for (; v != null; v = childAt(v, p)) {
            if (v.canScrollHorizontally(-1)) {
                return true;
            }
        }
        return false;
    }

    /** {@code shift}: a vertical-only scroll goes horizontal, without Shift in its meta state. */
    private void genericScroll(ViewRoot root, float x, float y, float dx, float dy, int stepsX,
            int stepsY, boolean shift) {
        final float[] hv = scrollAxes(root, dx, dy, stepsX, stepsY);
        float h = hv[0];
        float v = hv[1];
        if (h == 0f && v == 0f) {
            return;
        }
        int meta = mMetaState;
        if (shift && h == 0f) {
            h = -v;
            v = 0f;
            meta &= ~KeyEvent.META_SHIFT_MASK;
        }
        fillMouse(x, y, 0f);
        mCoords[0].setAxisValue(MotionEvent.AXIS_HSCROLL, h);
        mCoords[0].setAxisValue(MotionEvent.AXIS_VSCROLL, v);
        dispatchGeneric(root, mEventTime, MotionEvent.ACTION_SCROLL, meta);
    }

    /**
     * AXIS_HSCROLL and AXIS_VSCROLL (positive: right, up) of a scroll of {@code dx}/{@code dy}
     * px or wheel detents, in {@link #mScrollAxes}.
     */
    private float[] scrollAxes(ViewRoot root, float dx, float dy, int stepsX, int stepsY) {
        final ViewConfiguration vc = ViewConfiguration.get(root.getView().getContext());
        mScrollAxes[0] = stepsX != 0 ? stepsX : dx / vc.getScaledHorizontalScrollFactor();
        mScrollAxes[1] = stepsY != 0 ? -stepsY : -dy / vc.getScaledVerticalScrollFactor();
        return mScrollAxes;
    }

    /** One touchpad scroll frame: {@code dx}/{@code dy} px (positive: right, down). */
    private void swipe(ViewRoot root, float x, float y, float dx, float dy, boolean stop) {
        if (dx != 0f || dy != 0f) {
            if (mSwipe == SWIPE_NONE) {
                if (mHovering) {
                    hover(root, MotionEvent.ACTION_HOVER_EXIT, x, y);
                }
                mCursorX = mSwipeX = x;
                mCursorY = mSwipeY = y;
                mSwipeDownTime = mEventTime;
                mSwipe = sendSwipe(root, MotionEvent.ACTION_DOWN, 0f, 0f) ? SWIPE_TOUCH
                        : SWIPE_SCROLL;
            }
            if (mSwipe == SWIPE_TOUCH) {
                mSwipeX -= dx;
                mSwipeY -= dy;
                sendSwipe(root, MotionEvent.ACTION_MOVE, dx, dy);
            } else {
                genericScroll(root, mCursorX, mCursorY, dx, dy, 0, 0, false);
            }
        }
        if (stop && mSwipe != SWIPE_NONE) {
            endSwipe(root, MotionEvent.ACTION_UP);
        }
    }

    private void endSwipe(ViewRoot root, int action) {
        if (mSwipe == SWIPE_TOUCH) {
            sendSwipe(root, action, 0f, 0f);
        }
        mSwipe = SWIPE_NONE;
        hover(root, MotionEvent.ACTION_HOVER_ENTER, mCursorX, mCursorY);
    }

    private boolean sendSwipe(ViewRoot root, int action, float scrollX, float scrollY) {
        MotionEvent ev = swipeEvent(action, scrollX, scrollY);
        try {
            return root.dispatchTouch(ev);
        } finally {
            ev.recycle();
        }
    }

    /** A swipe event straight to {@code view}, in its coordinates. */
    private void sendSwipe(android.view.View view, int action, float scrollX, float scrollY) {
        MotionEvent ev = swipeEvent(action, scrollX, scrollY);
        try {
            view.dispatchTouchEvent(ev);
        } finally {
            ev.recycle();
        }
    }

    /** A touchpad swipe event at the fake finger ({@code mSwipeX}, {@code mSwipeY}). */
    private MotionEvent swipeEvent(int action, float scrollX, float scrollY) {
        MotionEvent.PointerProperties p = mProps[0];
        p.clear();
        p.id = 0;
        p.toolType = MotionEvent.TOOL_TYPE_FINGER;
        MotionEvent.PointerCoords c = mCoords[0];
        c.clear();
        c.x = mSwipeX;
        c.y = mSwipeY;
        c.pressure = 1f;
        c.setAxisValue(MotionEvent.AXIS_GESTURE_SCROLL_X_DISTANCE, scrollX);
        c.setAxisValue(MotionEvent.AXIS_GESTURE_SCROLL_Y_DISTANCE, scrollY);
        return MotionEvent.obtain(mSwipeDownTime, mEventTime, action, 1,
                mProps, mCoords, mMetaState, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_MOUSE, 0,
                action == MotionEvent.ACTION_CANCEL ? FLAG_IS_GENERATED_GESTURE
                        | MotionEvent.FLAG_CANCELED : FLAG_IS_GENERATED_GESTURE,
                MotionEvent.CLASSIFICATION_TWO_FINGER_SWIPE);
    }

    private void dispatchGeneric(ViewRoot root, long downTime, int action, int metaState) {
        MotionEvent ev = MotionEvent.obtain(downTime, mEventTime, action, 1,
                mProps, mCoords, metaState, mButtons, 1f, 1f, 0, 0, InputDevice.SOURCE_MOUSE, 0);
        try {
            root.dispatchGenericMotion(ev);
        } finally {
            ev.recycle();
        }
    }

    private static int buttonBit(int button) {
        switch (button) {
            case BTN_LEFT: return MotionEvent.BUTTON_PRIMARY;
            case BTN_LEFT + 1: return MotionEvent.BUTTON_SECONDARY;
            case BTN_LEFT + 2: return MotionEvent.BUTTON_TERTIARY;
            case BTN_LEFT + 3: return MotionEvent.BUTTON_BACK;
            case BTN_LEFT + 4: return MotionEvent.BUTTON_FORWARD;
            default: return 0;
        }
    }

    private void sendPointer(ViewRoot root, int action, float x, float y) {
        mPointerX = x;
        mPointerY = y;
        fillMouse(x, y, action == MotionEvent.ACTION_UP ? 0f : 1f);
        mProps[0].toolType = mPointerTool;
        dispatch(root, mPointerDownTime, action, 1, gestureButtons(), InputDevice.SOURCE_MOUSE);
    }

    /**
     * A press's ACTION_BUTTON_PRESS (after its DOWN) or a release's ACTION_BUTTON_RELEASE
     * (before its UP), as Android's cursor input mapper sends them, through the generic
     * motion dispatch to the view under the pointer, with the gesture's tool type and button
     * state (so a Compose pointer stays the same pointer).
     */
    private void sendButton(ViewRoot root, int action, int bit, float x, float y) {
        fillMouse(x, y, mButtons != 0 ? 1f : 0f);
        mProps[0].toolType = mPointerTool;
        MotionEvent ev = MotionEvent.obtain(mPointerDownTime, mEventTime, action, 1, mProps,
                mCoords, mMetaState, gestureButtons(), 1f, 1f, 0, 0, InputDevice.SOURCE_MOUSE,
                0);
        ev.setActionButton(bit);
        try {
            root.dispatchGenericMotion(ev);
        } finally {
            ev.recycle();
        }
    }

    /** The button state of a pressed gesture's events: none for a finger (class comment). */
    private int gestureButtons() {
        return mPointerTool == MotionEvent.TOOL_TYPE_FINGER ? 0 : mButtons;
    }

    private void fillMouse(float x, float y, float pressure) {
        MotionEvent.PointerProperties p = mProps[0];
        p.clear();
        p.id = 0;
        p.toolType = MotionEvent.TOOL_TYPE_MOUSE;
        MotionEvent.PointerCoords c = mCoords[0];
        c.clear();
        c.x = x;
        c.y = y;
        c.pressure = pressure;
    }

    // ---- touch ----

    /**
     * {@code kind}: 0 down, 1 motion, 2 up, 3 cancel (all points; no {@code time}: it takes
     * its own).
     */
    void touch(ViewRoot root, int kind, int id, float x, float y, long time) {
        if (kind == 1 && root != null) {
            touchMove(root, id, x, y, time);
            return;
        }
        flushMotion();
        if (root == null) {
            return;
        }
        mEventTime = kind == 3 ? SystemClock.uptimeMillis() : time;
        if (kind == 3) { // cancel
            if (mTouchCount > 0) {
                fillTouch();
                dispatch(root, mTouchDownTime, MotionEvent.ACTION_CANCEL, mTouchCount, 0,
                        InputDevice.SOURCE_TOUCHSCREEN);
                mTouchCount = 0;
            }
            return;
        }
        int index = -1;
        for (int i = 0; i < mTouchCount; i++) {
            if (mTouchIds[i] == id) {
                index = i;
                break;
            }
        }
        if (kind == 0) { // down
            if (index >= 0 || mTouchCount == MAX_POINTERS) {
                return;
            }
            index = mTouchCount++;
            mTouchIds[index] = id;
            mTouchPointerIds[index] = lowestFreePointerId(index);
        } else if (index < 0) {
            return;
        }
        mTouchX[index] = x;
        mTouchY[index] = y;
        final int action;
        if (kind == 0) {
            if (mTouchCount == 1) {
                mTouchDownTime = mEventTime;
                action = MotionEvent.ACTION_DOWN;
            } else {
                action = MotionEvent.ACTION_POINTER_DOWN
                        | index << MotionEvent.ACTION_POINTER_INDEX_SHIFT;
            }
        } else {
            action = mTouchCount == 1 ? MotionEvent.ACTION_UP : MotionEvent.ACTION_POINTER_UP
                    | index << MotionEvent.ACTION_POINTER_INDEX_SHIFT;
        }
        fillTouch();
        dispatch(root, mTouchDownTime, action, mTouchCount, 0, InputDevice.SOURCE_TOUCHSCREEN);
        if (kind == 2) {
            mTouchCount--;
            for (int i = index; i < mTouchCount; i++) {
                mTouchIds[i] = mTouchIds[i + 1];
                mTouchPointerIds[i] = mTouchPointerIds[i + 1];
                mTouchX[i] = mTouchX[i + 1];
                mTouchY[i] = mTouchY[i + 1];
            }
        }
    }

    /** A touch point moved: part of the sample at {@code time} (class comment). */
    private void touchMove(ViewRoot root, int id, float x, float y, long time) {
        int index = mTouchCount - 1;
        while (index >= 0 && mTouchIds[index] != id) {
            index--;
        }
        if (index < 0) {
            return;
        }
        final boolean unbuffered = root.unbufferedDispatch(InputDevice.SOURCE_TOUCHSCREEN);
        if (mTouchMoved && (time != mTouchMoveTime || root != mTouchRoot)) {
            commitTouchMove();
            if (unbuffered) {
                unpostFlush();
                dispatchBatch();
            }
        }
        mTouchX[index] = x;
        mTouchY[index] = y;
        if (!mTouchMoved) {
            mTouchMoved = true;
            mTouchMoveTime = time;
            mTouchRoot = root;
        }
        if (!mFlushPosted) {
            mFlushPosted = true;
            if (unbuffered) {
                // The frame's other motions come in this round of display events.
                mHandler.post(mFlushBatch);
            } else {
                Frames.current().post(Frames.CALLBACK_INPUT, mFlushBatch, null, 0);
            }
        }
    }

    /**
     * Adds the waiting touch sample to {@link #mBatch} (a MOVE with every point), first
     * dispatching a batch it can't join, as Android's input consumer ends a batch at a sample
     * from another source or window.
     */
    private void commitTouchMove() {
        if (!mTouchMoved) {
            return;
        }
        mTouchMoved = false;
        final ViewRoot root = mTouchRoot;
        mTouchRoot = null;
        fillTouch();
        if (mBatch != null && mBatchRoot == root
                && mBatch.getSource() == InputDevice.SOURCE_TOUCHSCREEN) {
            mBatch.addBatch(mTouchMoveTime, mCoords, mMetaState);
            return;
        }
        dispatchBatch();
        mBatch = MotionEvent.obtain(mTouchDownTime, mTouchMoveTime, MotionEvent.ACTION_MOVE,
                mTouchCount, mProps, mCoords, mMetaState, 0, 1f, 1f, 0, 0,
                InputDevice.SOURCE_TOUCHSCREEN, 0);
        mBatchRoot = root;
    }

    /** The lowest Android pointer id not used by the first {@code count} points. */
    private int lowestFreePointerId(int count) {
        for (int id = 0;; id++) {
            boolean used = false;
            for (int i = 0; i < count && !used; i++) {
                used = mTouchPointerIds[i] == id;
            }
            if (!used) {
                return id;
            }
        }
    }

    private void fillTouch() {
        for (int i = 0; i < mTouchCount; i++) {
            MotionEvent.PointerProperties p = mProps[i];
            p.clear();
            p.id = mTouchPointerIds[i];
            p.toolType = MotionEvent.TOOL_TYPE_FINGER;
            MotionEvent.PointerCoords c = mCoords[i];
            c.clear();
            c.x = mTouchX[i];
            c.y = mTouchY[i];
            c.pressure = 1f;
        }
    }

    private void dispatch(ViewRoot root, long downTime, int action, int count, int buttons,
            int source) {
        MotionEvent ev = MotionEvent.obtain(downTime, mEventTime, action, count,
                mProps, mCoords, mMetaState, buttons, 1f, 1f, 0, 0, source, 0);
        try {
            root.dispatchTouch(ev);
        } finally {
            ev.recycle();
        }
    }
}
