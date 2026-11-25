package androidx.compose.ui.platform;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.util.Log;
import android.view.MotionEvent;
import android.view.View;

/**
 * Stands in for a Compose view hosting a list under pull-to-refresh (its package is what
 * the input layer knows Compose views by), with Compose's input contract: a wheel up at the
 * list's top pulls the indicator (wheel scrolls are nested-scrolled as user input), a drag
 * down pulls it, and only a fling releases it, which Compose dispatches when a drag or a
 * touchpad pan ({@code CLASSIFICATION_TWO_FINGER_SWIPE} DOWN, MOVE, UP) ends, never after a
 * wheel. The indicator is an orange bar across the top as tall as the pull (at most 100
 * px). Logs (tag {@code Pull}) each pull's start and each release, and any plain tap.
 */
public final class PullStandIn extends View {
    private final Paint mPaint = new Paint();
    private float mPull;
    private float mLastY;
    private boolean mPan;

    public PullStandIn(Context context) {
        super(context);
        mPaint.setColor(0xffff4500);
    }

    @Override
    public boolean onGenericMotionEvent(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_SCROLL) {
            float v = e.getAxisValue(MotionEvent.AXIS_VSCROLL);
            if (v > 0) {
                pull(v * 20);
            }
            return true;
        }
        return super.onGenericMotionEvent(e);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        boolean pan = e.getClassification() == MotionEvent.CLASSIFICATION_TWO_FINGER_SWIPE;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                mPan = pan;
                mLastY = e.getY();
                break;
            case MotionEvent.ACTION_MOVE:
                // A pan moves by its gesture distance (positive: scrolling down), a drag by
                // its position.
                float dy = mPan ? -e.getAxisValue(MotionEvent.AXIS_GESTURE_SCROLL_Y_DISTANCE)
                        : e.getY() - mLastY;
                mLastY = e.getY();
                if (dy > 0) {
                    pull(dy);
                }
                break;
            case MotionEvent.ACTION_UP:
                if (mPull > 0) {
                    mPull = 0;
                    Log.d("Pull", "released by " + (mPan ? "pan" : "drag"));
                    invalidate();
                } else if (!mPan) {
                    Log.d("Pull", "tap");
                }
                break;
            default:
                break;
        }
        return true;
    }

    private void pull(float d) {
        if (mPull == 0) {
            Log.d("Pull", "pulled");
        }
        mPull = Math.min(100, mPull + d);
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (mPull > 0) {
            canvas.drawRect(0, 0, getWidth(), mPull, mPaint);
        }
    }
}
