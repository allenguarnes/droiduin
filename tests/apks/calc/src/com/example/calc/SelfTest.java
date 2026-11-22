package com.example.calc;

import android.os.SystemClock;
import android.util.Log;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.TextView;

import java.lang.reflect.Method;

/**
 * Drives the calculator from a script (system property {@code calc.script}) once its window
 * is up, through the window root's input entry points that the display bridge uses
 * ({@code dispatchTouch}, {@code dispatchKey}, {@code dispatchGenericMotion}, found by
 * reflection: the root is a framework class). Each step runs in its own message, so the
 * clicks a tap posts run before the next step. Space-separated steps:
 * <ul>
 *   <li>a key label ({@code 0}-{@code 9 . + - * / % = C BS NEG}): a mouse click on that key;
 *   <li>{@code k:NAME} or {@code k:SHIFT+NAME}: a key press of {@code KEYCODE_NAME};
 *   <li>{@code ?}: logs the result and the expression line;
 *   <li>{@code hover:LABEL}, {@code unhover}: the mouse hovers over a key, or the result;
 *       logs which keys are hovered and the hovered key's drawable state;
 *   <li>{@code scroll}: a wheel step over the result; logs what the result view received;
 *   <li>{@code resize:WxH}: resizes the window and waits for the relayout;
 *   <li>{@code layout}: logs the keypad's and some keys' bounds in the window;
 *   <li>{@code predraw}: cancels one draw from a pre-draw listener, waits for the next one;
 *   <li>{@code down:LABEL}, {@code up:LABEL}, {@code wait:MS}: a press or release alone,
 *       and a pause, for watching the pressed state in a window;
 *   <li>{@code frames}: from here on, times each drawn frame on the main thread (from the
 *       pre-draw listeners to the end of the traversal message, so recording and
 *       submitting are included); {@code finish} logs the count, average and maximum;
 *   <li>{@code noesc}: logs the touch mode changes seen; the calculator stops handling
 *       Escape (which then closes the window);
 *   <li>{@code finish}: finishes the Activity.
 * </ul>
 */
final class SelfTest {
    private static final String TAG = MainActivity.TAG;
    private static final String LABELS = "0123456789.+-*/%=";
    private static final int[] LABEL_IDS = {
        R.id.digit0, R.id.digit1, R.id.digit2, R.id.digit3, R.id.digit4, R.id.digit5,
        R.id.digit6, R.id.digit7, R.id.digit8, R.id.digit9, R.id.point, R.id.add,
        R.id.subtract, R.id.multiply, R.id.divide, R.id.percent, R.id.equals,
    };

    private final MainActivity mActivity;
    private final String[] mSteps;
    private int mNext;
    private String mSequence = "";
    private Object mRoot;
    private int mTouchModeChanges;
    private int mGlobalLayouts;
    private long mDownTime;
    private int mFrames;
    private long mFrameNanos;
    private long mMaxFrameNanos;

    SelfTest(MainActivity activity, String script) {
        mActivity = activity;
        mSteps = script.trim().split("\\s+");
    }

    /** Runs the script after the window's first traversal. */
    void start() {
        final View decor = mActivity.getWindow().getDecorView();
        final ViewTreeObserver observer = decor.getViewTreeObserver();
        observer.addOnTouchModeChangeListener(new ViewTreeObserver.OnTouchModeChangeListener() {
            @Override
            public void onTouchModeChanged(boolean inTouchMode) {
                mTouchModeChanges++;
            }
        });
        observer.addOnGlobalLayoutListener(new ViewTreeObserver.OnGlobalLayoutListener() {
            @Override
            public void onGlobalLayout() {
                mGlobalLayouts++;
            }
        });
        decor.post(new Runnable() {
            @Override
            public void run() {
                mRoot = decor.getParent();
                Log.d(TAG, "observer floating merged=" + !observer.isAlive()
                        + " same=" + (decor.getViewTreeObserver() == mActivity.findViewById(
                                R.id.keypad).getViewTreeObserver())
                        + " globalLayouts=" + mGlobalLayouts);
                next();
            }
        });
    }

    private void next() {
        mActivity.getWindow().getDecorView().post(new Runnable() {
            @Override
            public void run() {
                if (mNext < mSteps.length) {
                    step(mSteps[mNext++]);
                }
            }
        });
    }

    private void step(String step) {
        if (step.equals("?")) {
            Log.d(TAG, "[" + mSequence + "] display=" + mActivity.displayText() + " expr="
                    + mActivity.expressionText());
            mSequence = "";
        } else if (step.startsWith("k:")) {
            press(step.substring(2));
            mSequence += step + " ";
        } else if (step.startsWith("hover:")) {
            hover(keyView(step.substring(6)));
        } else if (step.equals("unhover")) {
            hover(mActivity.findViewById(R.id.display));
        } else if (step.equals("scroll")) {
            afterLayout(new Runnable() {
                @Override
                public void run() {
                    scroll();
                    next();
                }
            });
            return; // continues once the display is laid out with its current text
        } else if (step.startsWith("resize:")) {
            resize(step.substring(7));
            return; // continues after the relayout
        } else if (step.equals("layout")) {
            logLayout();
        } else if (step.equals("predraw")) {
            cancelOneDraw();
            return; // continues after the next draw
        } else if (step.startsWith("down:")) {
            mDownTime = SystemClock.uptimeMillis();
            click(keyView(step.substring(5)), MotionEvent.ACTION_DOWN);
        } else if (step.startsWith("up:")) {
            click(keyView(step.substring(3)), MotionEvent.ACTION_UP);
        } else if (step.startsWith("wait:")) {
            mActivity.getWindow().getDecorView().postDelayed(new Runnable() {
                @Override
                public void run() {
                    next();
                }
            }, Long.parseLong(step.substring(5)));
            return;
        } else if (step.equals("noesc")) {
            Log.d(TAG, "touchModeChanges=" + mTouchModeChanges);
            mActivity.mEscapeClears = false;
        } else if (step.equals("frames")) {
            timeFrames();
        } else if (step.equals("finish")) {
            if (mFrames > 0) {
                Log.i(TAG, String.format("%d frames, main thread avg %.3f ms, max %.3f ms",
                        mFrames, mFrameNanos / 1e6 / mFrames, mMaxFrameNanos / 1e6));
            }
            Log.d(TAG, "touchModeChanges=" + mTouchModeChanges);
            mActivity.finish();
            return;
        } else {
            tap(keyView(step));
            mSequence += step;
        }
        next();
    }

    private View keyView(String label) {
        final int id;
        if (label.equals("C")) {
            id = R.id.clear;
        } else if (label.equals("BS")) {
            id = R.id.backspace;
        } else if (label.equals("NEG")) {
            id = R.id.negate;
        } else if (label.length() == 1 && LABELS.indexOf(label.charAt(0)) >= 0) {
            id = LABEL_IDS[LABELS.indexOf(label.charAt(0))];
        } else {
            throw new IllegalArgumentException("no key " + label);
        }
        return mActivity.findViewById(id);
    }

    private float[] center(View v) {
        int[] location = new int[2];
        v.getLocationInWindow(location);
        return new float[] {location[0] + v.getWidth() / 2f, location[1] + v.getHeight() / 2f};
    }

    private boolean invoke(String method, Class<?> type, Object arg) {
        try {
            Method m = mRoot.getClass().getMethod(method, type);
            return (Boolean) m.invoke(mRoot, arg);
        } catch (ReflectiveOperationException e) {
            throw new RuntimeException(e);
        }
    }

    private MotionEvent mouse(long downTime, int action, float x, float y, int buttons) {
        return mouse(downTime, action, x, y, buttons, 0f);
    }

    private MotionEvent mouse(long downTime, int action, float x, float y, int buttons,
            float vscroll) {
        MotionEvent.PointerProperties[] props = {new MotionEvent.PointerProperties()};
        props[0].id = 0;
        props[0].toolType = MotionEvent.TOOL_TYPE_MOUSE;
        MotionEvent.PointerCoords[] coords = {new MotionEvent.PointerCoords()};
        coords[0].x = x;
        coords[0].y = y;
        coords[0].pressure = buttons != 0 ? 1f : 0f;
        coords[0].setAxisValue(MotionEvent.AXIS_VSCROLL, vscroll);
        return MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, 1, props, coords,
                0, buttons, 1f, 1f, 0, 0, InputDevice.SOURCE_MOUSE, 0);
    }

    /** A primary-button click at the key's center. */
    private void tap(View key) {
        mDownTime = SystemClock.uptimeMillis();
        click(key, MotionEvent.ACTION_DOWN);
        click(key, MotionEvent.ACTION_UP);
    }

    private void click(View key, int action) {
        float[] c = center(key);
        MotionEvent ev = mouse(mDownTime, action, c[0], c[1],
                action == MotionEvent.ACTION_DOWN ? MotionEvent.BUTTON_PRIMARY : 0);
        invoke("dispatchTouch", MotionEvent.class, ev);
        ev.recycle();
    }

    private void timeFrames() {
        final View decor = mActivity.getWindow().getDecorView();
        final android.os.Handler handler = decor.getHandler();
        final long[] start = new long[1];
        final Runnable end = new Runnable() {
            @Override
            public void run() {
                long nanos = System.nanoTime() - start[0];
                mFrames++;
                mFrameNanos += nanos;
                mMaxFrameNanos = Math.max(mMaxFrameNanos, nanos);
            }
        };
        decor.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
            @Override
            public boolean onPreDraw() {
                start[0] = System.nanoTime();
                // Runs right after the traversal message, before anything else queued.
                handler.postAtFrontOfQueue(end);
                return true;
            }
        });
    }

    private void press(String name) {
        int meta = 0;
        if (name.startsWith("SHIFT+")) {
            meta = KeyEvent.META_SHIFT_ON | KeyEvent.META_SHIFT_LEFT_ON;
            name = name.substring(6);
        }
        int code = KeyEvent.keyCodeFromString("KEYCODE_" + name);
        long now = SystemClock.uptimeMillis();
        invoke("dispatchKey", KeyEvent.class,
                new KeyEvent(now, now, KeyEvent.ACTION_DOWN, code, 0, meta));
        invoke("dispatchKey", KeyEvent.class,
                new KeyEvent(now, now + 20, KeyEvent.ACTION_UP, code, 0, meta));
    }

    private void hover(View target) {
        float[] c = center(target);
        MotionEvent move = mouse(SystemClock.uptimeMillis(), MotionEvent.ACTION_HOVER_MOVE,
                c[0], c[1], 0);
        boolean handled = invoke("dispatchGenericMotion", MotionEvent.class, move);
        move.recycle();
        StringBuilder hovered = new StringBuilder();
        ViewGroup keypad = (ViewGroup) mActivity.findViewById(R.id.keypad);
        for (int i = 0; i < keypad.getChildCount(); i++) {
            View k = keypad.getChildAt(i);
            if (k.isHovered()) {
                hovered.append(((TextView) k).getText()).append(' ');
                boolean state = false;
                for (int s : k.getDrawableState()) {
                    state |= s == android.R.attr.state_hovered;
                }
                hovered.append("state_hovered=").append(state).append(' ');
            }
        }
        Log.d(TAG, "hover " + mActivity.getResources().getResourceEntryName(target.getId())
                + " handled=" + handled + " hovered: "
                + (hovered.length() == 0 ? "none" : hovered.toString().trim()));
    }

    private void scroll() {
        final View display = mActivity.findViewById(R.id.display);
        final StringBuilder got = new StringBuilder("nothing");
        display.setOnGenericMotionListener(new View.OnGenericMotionListener() {
            @Override
            public boolean onGenericMotion(View v, MotionEvent event) {
                got.setLength(0);
                got.append(MotionEvent.actionToString(event.getAction())).append(" vscroll=")
                        .append(event.getAxisValue(MotionEvent.AXIS_VSCROLL)).append(" at ")
                        .append((int) event.getX()).append(',').append((int) event.getY());
                return true;
            }
        });
        float[] c = center(display);
        MotionEvent scroll = mouse(SystemClock.uptimeMillis(), MotionEvent.ACTION_SCROLL, c[0],
                c[1], 0, -1f);
        boolean handled = invoke("dispatchGenericMotion", MotionEvent.class, scroll);
        scroll.recycle();
        display.setOnGenericMotionListener(null);
        Log.d(TAG, "scroll handled=" + handled + " display got " + got);
    }

    private void resize(String size) {
        String[] wh = size.split("x");
        final int w = Integer.parseInt(wh[0]);
        final int h = Integer.parseInt(wh[1]);
        final ViewTreeObserver observer = mActivity.getWindow().getDecorView()
                .getViewTreeObserver();
        observer.addOnGlobalLayoutListener(new ViewTreeObserver.OnGlobalLayoutListener() {
            @Override
            public void onGlobalLayout() {
                observer.removeOnGlobalLayoutListener(this);
                View decor = mActivity.getWindow().getDecorView();
                Log.d(TAG, "resized to " + decor.getWidth() + "x" + decor.getHeight()
                        + " display=" + mActivity.displayText());
                next();
            }
        });
        try {
            mRoot.getClass().getMethod("setWindowSize", int.class, int.class)
                    .invoke(mRoot, w, h);
        } catch (ReflectiveOperationException e) {
            throw new RuntimeException(e);
        }
    }

    private void logLayout() {
        StringBuilder sb = new StringBuilder("layout");
        int[] ids = {R.id.keypad, R.id.clear, R.id.divide, R.id.digit7, R.id.negate,
            R.id.digit0, R.id.point, R.id.equals};
        int[] location = new int[2];
        for (int id : ids) {
            View v = mActivity.findViewById(id);
            v.getLocationInWindow(location);
            sb.append(' ').append(mActivity.getResources().getResourceEntryName(id))
                    .append(" [").append(location[0]).append(',').append(location[1])
                    .append("][").append(location[0] + v.getWidth()).append(',')
                    .append(location[1] + v.getHeight()).append(']');
        }
        Log.d(TAG, sb.toString());
    }

    /**
     * Runs {@code then} once no layout is pending. Steps run between frames, so views can
     * still have the geometry of an earlier text (the display's height depends on it) until
     * the next traversal; hit testing and getLocationInWindow both use that geometry.
     */
    private void afterLayout(final Runnable then) {
        final View decor = mActivity.getWindow().getDecorView();
        if (!decor.isLayoutRequested()) {
            then.run();
            return;
        }
        final ViewTreeObserver observer = decor.getViewTreeObserver();
        observer.addOnGlobalLayoutListener(new ViewTreeObserver.OnGlobalLayoutListener() {
            @Override
            public void onGlobalLayout() {
                final ViewTreeObserver.OnGlobalLayoutListener self = this;
                // Listeners can't be removed while the layout dispatches.
                decor.post(new Runnable() {
                    @Override
                    public void run() {
                        observer.removeOnGlobalLayoutListener(self);
                        then.run();
                    }
                });
            }
        });
    }

    private void cancelOneDraw() {
        final View decor = mActivity.getWindow().getDecorView();
        final ViewTreeObserver observer = decor.getViewTreeObserver();
        final int[] preDraws = new int[1];
        observer.addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
            @Override
            public boolean onPreDraw() {
                if (++preDraws[0] == 1) {
                    return false; // cancel this draw
                }
                observer.removeOnPreDrawListener(this);
                return true;
            }
        });
        observer.addOnDrawListener(new ViewTreeObserver.OnDrawListener() {
            @Override
            public void onDraw() {
                final ViewTreeObserver.OnDrawListener self = this;
                Log.d(TAG, "drawn after " + preDraws[0] + " pre-draws");
                // Listeners can't be removed while the draw dispatches.
                decor.post(new Runnable() {
                    @Override
                    public void run() {
                        observer.removeOnDrawListener(self);
                        next();
                    }
                });
            }
        });
        decor.invalidate();
    }
}
