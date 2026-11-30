package droiduin.ndk;

import android.app.NativeActivity;
import android.os.Handler;
import android.os.Looper;
import android.view.InputQueue;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.SurfaceView;

import java.lang.reflect.Constructor;

/**
 * A {@link NativeActivity}'s content: a full-window SurfaceView (its surface is the native
 * window) that queues the window's input for the native {@code AInputQueue}
 * ({@code ndk/shim/input.rs}) instead of handling it, as Android's window input channel
 * does for a native activity. The queue exists while the view is attached: attaching calls
 * the activity's {@code onInputQueueCreated}, detaching its {@code onInputQueueDestroyed}.
 *
 * <p>Touch, hover, generic motion, captured pointer and key events are copied into one native call each. A
 * key the native code finishes unhandled comes back through {@link #onUnhandledKey} and
 * gets the framework's fallbacks on the main thread: an Escape as Back (queued again with
 * {@code FLAG_FALLBACK}), a Back release as {@code onBackPressed}.
 */
public final class NativeContentView extends SurfaceView {
    static {
        droiduin.Native.bind(NativeContentView.class);
    }

    /**
     * Axes per pointer passed natively: AXIS_X (0) through AXIS_RELATIVE_Y (28), for captured
     * pointer events' relative axes.
     */
    private static final int AXES = 29;

    private static Constructor<InputQueue> sQueueConstructor;

    private final NativeActivity mActivity;
    private final Handler mMain = new Handler(Looper.getMainLooper());
    private InputQueue mQueueToken;
    /** The native queue, 0 without one (main thread). */
    private long mQueue;
    private int[] mPointers = new int[2];
    private float[] mAxes = new float[AXES];

    public NativeContentView(NativeActivity activity) {
        super(activity);
        mActivity = activity;
        setFocusable(true);
        setFocusableInTouchMode(true);
    }

    /** The native queue the activity made for this view (0: none). */
    public void setQueue(long queue) {
        mQueue = queue;
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        requestFocus();
        mQueueToken = newInputQueue();
        mActivity.onInputQueueCreated(mQueueToken);
    }

    @Override
    protected void onDetachedFromWindow() {
        if (mQueueToken != null) {
            mActivity.onInputQueueDestroyed(mQueueToken);
            mQueueToken = null;
        }
        super.onDetachedFromWindow();
    }

    /** An {@link InputQueue} object to hand the activity (its constructor is hidden). */
    private static InputQueue newInputQueue() {
        try {
            if (sQueueConstructor == null) {
                Constructor<InputQueue> c = InputQueue.class.getDeclaredConstructor();
                c.setAccessible(true);
                sQueueConstructor = c;
            }
            return sQueueConstructor.newInstance();
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        return queueMotion(event);
    }

    @Override
    public boolean onGenericMotionEvent(MotionEvent event) {
        return queueMotion(event);
    }

    @Override
    public boolean onHoverEvent(MotionEvent event) {
        return queueMotion(event);
    }

    /** Captured pointer events ({@code SOURCE_MOUSE_RELATIVE}) go to the queue too. */
    @Override
    public boolean onCapturedPointerEvent(MotionEvent event) {
        return queueMotion(event);
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (mQueue == 0) {
            return super.dispatchKeyEvent(event);
        }
        queueKey(event);
        return true;
    }

    private boolean queueMotion(MotionEvent e) {
        if (mQueue == 0) {
            return false;
        }
        int n = e.getPointerCount();
        if (mPointers.length < 2 * n) {
            mPointers = new int[2 * n];
            mAxes = new float[AXES * n];
        }
        for (int i = 0; i < n; i++) {
            mPointers[2 * i] = e.getPointerId(i);
            mPointers[2 * i + 1] = e.getToolType(i);
            for (int axis = 0; axis < AXES; axis++) {
                mAxes[AXES * i + axis] = e.getAxisValue(axis, i);
            }
        }
        nMotion(mQueue, e.getAction(), e.getActionButton(), e.getFlags(), e.getEdgeFlags(),
                e.getMetaState(), e.getButtonState(), e.getDeviceId(), e.getSource(),
                e.getDownTime(), e.getEventTimeNanos(), e.getX() - e.getRawX(),
                e.getY() - e.getRawY(), e.getXPrecision(), e.getYPrecision(), n, mPointers,
                mAxes);
        return true;
    }

    private void queueKey(KeyEvent e) {
        nKey(mQueue, e.getAction(), e.getKeyCode(), e.getScanCode(), e.getMetaState(),
                e.getRepeatCount(), e.getFlags(), e.getDeviceId(), e.getSource(),
                e.getDownTime(), e.getEventTime() * 1_000_000L);
    }

    /** From the native queue (any thread): a key the native code did not handle. */
    private void onUnhandledKey(int action, int keyCode, int scanCode, int metaState,
            int repeatCount, int flags, int deviceId, int source, long downTime,
            long eventTimeNanos) {
        final KeyEvent e = new KeyEvent(downTime, eventTimeNanos / 1_000_000L, action, keyCode,
                repeatCount, metaState, deviceId, scanCode, flags, source);
        mMain.post(new Runnable() {
            @Override
            public void run() {
                fallback(e);
            }
        });
    }

    /** The framework's handling of an unhandled key (main thread). */
    private void fallback(KeyEvent e) {
        int code = e.getKeyCode();
        if (code == KeyEvent.KEYCODE_ESCAPE && e.hasNoModifiers()
                && (e.getFlags() & KeyEvent.FLAG_FALLBACK) == 0) {
            if (mQueue != 0) {
                queueKey(new KeyEvent(e.getDownTime(), e.getEventTime(), e.getAction(),
                        KeyEvent.KEYCODE_BACK, e.getRepeatCount(), e.getMetaState(),
                        e.getDeviceId(), e.getScanCode(), e.getFlags() | KeyEvent.FLAG_FALLBACK,
                        e.getSource()));
            }
        } else if (code == KeyEvent.KEYCODE_BACK && e.getAction() == KeyEvent.ACTION_UP
                && !e.isCanceled()) {
            mActivity.onBackPressed();
        }
    }

    private static native void nMotion(long queue, int action, int actionButton, int flags,
            int edgeFlags, int metaState, int buttonState, int deviceId, int source,
            long downTimeMillis, long eventTimeNanos, float xOffset, float yOffset,
            float xPrecision, float yPrecision, int pointerCount, int[] pointers, float[] axes);

    private static native void nKey(long queue, int action, int keyCode, int scanCode,
            int metaState, int repeatCount, int flags, int deviceId, int source,
            long downTimeMillis, long eventTimeNanos);
}
