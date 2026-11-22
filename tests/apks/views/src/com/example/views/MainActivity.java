package com.example.views;

import android.app.Activity;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ViewSwitcher;

/**
 * Inflates a layout of fixed-size views, then, after the first layout: switches a ViewSwitcher's
 * children, taps the button with synthetic touch events through the decor view, clicks it
 * again from the keyboard (Tab, Enter), presses Back (which finishes the Activity), and times
 * inflating and laying out a 50-view layout.
 */
public class MainActivity extends Activity {
    static final String TAG = "Views";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        long start = System.nanoTime();
        setContentView(R.layout.activity_main);
        Log.d(TAG, "setContentView " + (System.nanoTime() - start) / 1000 + " us");

        final Button button = (Button) findViewById(R.id.button);
        Log.d(TAG, "button clickable=" + button.isClickable() + " text=" + button.getText());
        button.setOnClickListener(new View.OnClickListener() {
            private int mClicks;

            @Override
            public void onClick(View v) {
                Log.d(TAG, "clicked " + getResources().getResourceEntryName(v.getId()));
                if (++mClicks == 1) {
                    useKeyboard();
                } else {
                    pressBack();
                }
            }
        });
        // Runs once the window is attached, after its first traversal.
        getWindow().getDecorView().post(new Runnable() {
            @Override
            public void run() {
                switchViews();
                tap(findViewById(R.id.w1)); // not clickable: no click
                tap(button);
            }
        });
    }

    /** ViewSwitcher: the inflated one shows its next child; a factory-made one gets two. */
    private void switchViews() {
        ViewSwitcher switcher = (ViewSwitcher) findViewById(R.id.switcher);
        logSwitcher(switcher);
        switcher.showNext();
        logSwitcher(switcher);
        switcher.showNext(); // wraps around
        logSwitcher(switcher);

        ViewSwitcher made = new ViewSwitcher(this);
        made.setFactory(new ViewSwitcher.ViewFactory() {
            @Override
            public View makeView() {
                return new View(MainActivity.this);
            }
        });
        Log.d(TAG, "factory children=" + made.getChildCount()
                + " next=" + made.indexOfChild(made.getNextView()));
    }

    private static void logSwitcher(ViewSwitcher switcher) {
        Log.d(TAG, "switcher displayed=" + switcher.getDisplayedChild()
                + " visibility=" + switcher.getChildAt(0).getVisibility()
                + "," + switcher.getChildAt(1).getVisibility());
    }

    /** DOWN then UP at the center of {@code target}, in window coordinates. */
    private void tap(View target) {
        int[] location = new int[2];
        target.getLocationInWindow(location);
        float x = location[0] + target.getWidth() / 2f;
        float y = location[1] + target.getHeight() / 2f;
        View decor = getWindow().getDecorView();
        long now = SystemClock.uptimeMillis();
        MotionEvent down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, x, y, 0);
        boolean handledDown = decor.dispatchTouchEvent(down);
        boolean pressed = target.isPressed();
        MotionEvent up = MotionEvent.obtain(now, now + 50, MotionEvent.ACTION_UP, x, y, 0);
        boolean handledUp = decor.dispatchTouchEvent(up);
        down.recycle();
        up.recycle();
        Log.d(TAG, "tap " + getResources().getResourceEntryName(target.getId()) + " at "
                + (int) x + "," + (int) y + " handled=" + handledDown + "," + handledUp
                + " pressed=" + pressed);
    }

    /**
     * Tab (leaves touch mode, focuses the only focusable view) then Enter (clicks it),
     * through the window root's key entry point that the display bridge uses.
     */
    private void useKeyboard() {
        sendKey(KeyEvent.KEYCODE_TAB);
        View focused = getCurrentFocus();
        Log.d(TAG, "after tab: focused="
                + (focused != null ? getResources().getResourceEntryName(focused.getId()) : null)
                + " inTouchMode=" + focused.isInTouchMode());
        sendKey(KeyEvent.KEYCODE_ENTER);
    }

    private void sendKey(int keyCode) {
        Object root = getWindow().getDecorView().getParent();
        try {
            java.lang.reflect.Method dispatchKey =
                    root.getClass().getMethod("dispatchKey", KeyEvent.class);
            long now = SystemClock.uptimeMillis();
            dispatchKey.invoke(root, new KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0));
            dispatchKey.invoke(root, new KeyEvent(now, now + 50, KeyEvent.ACTION_UP, keyCode, 0));
        } catch (ReflectiveOperationException e) {
            throw new RuntimeException(e);
        }
    }

    private void pressBack() {
        timeLayout();
        View decor = getWindow().getDecorView();
        long now = SystemClock.uptimeMillis();
        decor.dispatchKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_DOWN,
                KeyEvent.KEYCODE_BACK, 0));
        decor.dispatchKeyEvent(new KeyEvent(now, now + 50, KeyEvent.ACTION_UP,
                KeyEvent.KEYCODE_BACK, 0));
    }

    /** Inflate + measure + layout of a 50-view layout: cold, then warm averages. */
    private void timeLayout() {
        LayoutInflater inflater = getLayoutInflater();
        int w = View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY);
        int h = View.MeasureSpec.makeMeasureSpec(1200, View.MeasureSpec.EXACTLY);
        for (int round = 0; round < 2; round++) {
            int runs = round == 0 ? 1 : 200;
            long inflate = 0;
            long layout = 0;
            long relayout = 0;
            for (int i = 0; i < runs; i++) {
                FrameLayout parent = new FrameLayout(this);
                long t0 = System.nanoTime();
                View root = inflater.inflate(R.layout.perf, parent, false);
                long t1 = System.nanoTime();
                root.measure(w, h);
                root.layout(0, 0, root.getMeasuredWidth(), root.getMeasuredHeight());
                long t2 = System.nanoTime();
                root.requestLayout();
                root.measure(w, h);
                root.layout(0, 0, root.getMeasuredWidth(), root.getMeasuredHeight());
                long t3 = System.nanoTime();
                inflate += t1 - t0;
                layout += t2 - t1;
                relayout += t3 - t2;
            }
            Log.i(TAG, (round == 0 ? "cold" : "warm") + " 50 views: inflate "
                    + inflate / runs / 1000 + " us, first measure+layout "
                    + layout / runs / 1000 + " us, relayout " + relayout / runs / 1000 + " us");
        }
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        Log.d(TAG, "onBackPressed");
        super.onBackPressed();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        Log.d(TAG, "onWindowFocusChanged " + hasFocus);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        Log.d(TAG, "onDestroy");
    }
}
