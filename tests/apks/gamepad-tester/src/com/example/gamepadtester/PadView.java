package com.example.gamepadtester;

import android.content.Context;
import android.content.res.TypedArray;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;

/**
 * Draws one controller's state: sticks as circles with a dot, triggers as bars, the hat and
 * D-pad, and the buttons lit while held. Laid out in a 200 x 110 unit box scaled to fit.
 */
final class PadView extends View {
    /** One controller's last axis values (by axis id) and held keys (by key code). */
    static final class State {
        final float[] axes = new float[64];
        final boolean[] keys = new boolean[KeyEvent.getMaxKeyCode() + 1];

        float axis(int axis) {
            return axis < axes.length ? axes[axis] : 0;
        }

        boolean key(int code) {
            return code >= 0 && code < keys.length && keys[code];
        }
    }

    private static final State EMPTY = new State();

    private final Paint mLine = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mFill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mText = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF mRect = new RectF();
    private final StringBuilder mLabel = new StringBuilder(32);
    private final int mIdle;
    private final int mLit;
    /** Text on a lit button: the window background's color. */
    private final int mOnLit;
    private final float mMaxHeight;
    private State mState;
    private String mTitle = "No controller";
    private float mUnit;
    private Canvas mCanvas;

    PadView(Context context) {
        super(context);
        TypedArray a = context.obtainStyledAttributes(
                new int[] {android.R.attr.textColorPrimary, android.R.attr.colorAccent,
                    android.R.attr.colorBackground});
        int text = a.getColor(0, 0xffffffff);
        mLit = a.getColor(1, 0xff2196f3);
        mOnLit = a.getColor(2, 0xff000000);
        a.recycle();
        mIdle = (text & 0x00ffffff) | 0x70000000;
        mText.setColor(text);
        mText.setTextAlign(Paint.Align.CENTER);
        mLine.setStyle(Paint.Style.STROKE);
        mMaxHeight = 280 * getResources().getDisplayMetrics().density;
        setFocusable(true);
        setFocusableInTouchMode(true);
        setContentDescription("Controller view");
    }

    /** Shows {@code state} (null: none) under {@code title}. */
    void show(State state, String title) {
        mState = state;
        mTitle = title;
        invalidate();
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        int w = MeasureSpec.getSize(widthSpec);
        setMeasuredDimension(w, (int) Math.min(w * 0.55f, mMaxHeight));
    }

    @Override
    protected void onDraw(Canvas c) {
        mCanvas = c;
        mUnit = Math.min(getWidth() / 200f, getHeight() / 110f);
        c.save();
        c.translate((getWidth() - 200 * mUnit) / 2, (getHeight() - 110 * mUnit) / 2);
        mLine.setStrokeWidth(mUnit * 0.8f);
        mText.setTextSize(mUnit * 5);
        State s = mState != null ? mState : EMPTY;
        text(mTitle, 100, 6);

        trigger(s, 10, MotionEvent.AXIS_LTRIGGER, MotionEvent.AXIS_BRAKE, KeyEvent.KEYCODE_BUTTON_L2, "LT", "BRK");
        trigger(s, 150, MotionEvent.AXIS_RTRIGGER, MotionEvent.AXIS_GAS, KeyEvent.KEYCODE_BUTTON_R2, "RT", "GAS");
        pill(s, KeyEvent.KEYCODE_BUTTON_L1, 10, 28, 50, 36, "L1");
        pill(s, KeyEvent.KEYCODE_BUTTON_R1, 150, 28, 190, 36, "R1");

        stick(s, 45, 58, MotionEvent.AXIS_X, MotionEvent.AXIS_Y, KeyEvent.KEYCODE_BUTTON_THUMBL, "L");
        stick(s, 130, 84, MotionEvent.AXIS_Z, MotionEvent.AXIS_RZ, KeyEvent.KEYCODE_BUTTON_THUMBR, "R");

        float hx = s.axis(MotionEvent.AXIS_HAT_X), hy = s.axis(MotionEvent.AXIS_HAT_Y);
        pad(s.key(KeyEvent.KEYCODE_DPAD_UP) || hy < -0.5f, 70, 75);
        pad(s.key(KeyEvent.KEYCODE_DPAD_DOWN) || hy > 0.5f, 70, 93);
        pad(s.key(KeyEvent.KEYCODE_DPAD_LEFT) || hx < -0.5f, 61, 84);
        pad(s.key(KeyEvent.KEYCODE_DPAD_RIGHT) || hx > 0.5f, 79, 84);
        mLabel.setLength(0);
        mLabel.append("hat ");
        num(hx).append(' ');
        num(hy);
        text(mLabel, 70, 107);

        button(s, KeyEvent.KEYCODE_BUTTON_Y, 160, 47, "Y");
        button(s, KeyEvent.KEYCODE_BUTTON_A, 160, 69, "A");
        button(s, KeyEvent.KEYCODE_BUTTON_X, 149, 58, "X");
        button(s, KeyEvent.KEYCODE_BUTTON_B, 171, 58, "B");

        pill(s, KeyEvent.KEYCODE_BUTTON_SELECT, 75, 44, 92, 50, "SELECT");
        pill(s, KeyEvent.KEYCODE_BUTTON_MODE, 94, 44, 106, 50, "MODE");
        pill(s, KeyEvent.KEYCODE_BUTTON_START, 108, 44, 125, 50, "START");
        c.restore();
        mCanvas = null;
    }

    private void trigger(State s, float x, int axis, int alt, int key, String name, String altName) {
        float v = Math.max(s.axis(axis), s.axis(alt));
        mRect.set(u(x), u(12), u(x + 40), u(21));
        fillTo(mRect, Math.max(0, Math.min(1, v)));
        outline(mRect, s.key(key));
        mLabel.setLength(0);
        mLabel.append(name).append(' ');
        num(s.axis(axis)).append("  ").append(altName).append(' ');
        num(s.axis(alt));
        text(mLabel, x + 20, 27);
    }

    private void stick(State s, float cx, float cy, int ax, int ay, int key, String name) {
        float r = 15;
        boolean pressed = s.key(key);
        mFill.setColor(pressed ? mLit : mIdle);
        mFill.setAlpha(pressed ? 0x80 : 0x20);
        mCanvas.drawCircle(u(cx), u(cy), u(r), mFill);
        mLine.setColor(pressed ? mLit : mIdle);
        mCanvas.drawCircle(u(cx), u(cy), u(r), mLine);
        float x = Math.max(-1, Math.min(1, s.axis(ax))), y = Math.max(-1, Math.min(1, s.axis(ay)));
        mFill.setColor(mLit);
        mCanvas.drawCircle(u(cx + x * r), u(cy + y * r), u(3.5f), mFill);
        mLabel.setLength(0);
        mLabel.append(name).append(' ');
        num(s.axis(ax)).append(' ');
        num(s.axis(ay));
        text(mLabel, cx, cy + r + 7);
    }

    private void pad(boolean lit, float cx, float cy) {
        mRect.set(u(cx - 4), u(cy - 4), u(cx + 4), u(cy + 4));
        fillTo(mRect, lit ? 1 : 0);
        outline(mRect, lit);
    }

    private void button(State s, int key, float cx, float cy, String name) {
        boolean lit = s.key(key);
        mFill.setColor(lit ? mLit : mIdle);
        mFill.setAlpha(lit ? 0xff : 0x20);
        mCanvas.drawCircle(u(cx), u(cy), u(5.5f), mFill);
        mLine.setColor(lit ? mLit : mIdle);
        mCanvas.drawCircle(u(cx), u(cy), u(5.5f), mLine);
        label(name, cx, cy + 1.8f, lit);
    }

    private void pill(State s, int key, float l, float t, float r, float b, String name) {
        boolean lit = s.key(key);
        mRect.set(u(l), u(t), u(r), u(b));
        fillTo(mRect, lit ? 1 : 0);
        outline(mRect, lit);
        float size = mText.getTextSize();
        mText.setTextSize(Math.min(size, u(b - t) * 0.6f));
        label(name, (l + r) / 2, b - (b - t) * 0.25f, lit);
        mText.setTextSize(size);
    }

    /** Fills the left {@code part} (0..1) of {@code rect}. */
    private void fillTo(RectF rect, float part) {
        if (part <= 0) {
            return;
        }
        float right = rect.right;
        rect.right = rect.left + rect.width() * part;
        mFill.setColor(mLit);
        mCanvas.drawRoundRect(rect, u(1.5f), u(1.5f), mFill);
        rect.right = right;
    }

    private void outline(RectF rect, boolean lit) {
        mLine.setColor(lit ? mLit : mIdle);
        mCanvas.drawRoundRect(rect, u(1.5f), u(1.5f), mLine);
    }

    /** A button's name, readable on its lit fill. */
    private void label(String name, float cx, float baseline, boolean lit) {
        int color = mText.getColor();
        if (lit) {
            mText.setColor(mOnLit);
        }
        text(name, cx, baseline);
        mText.setColor(color);
    }

    private void text(CharSequence t, float cx, float baseline) {
        mCanvas.drawText(t, 0, t.length(), u(cx), u(baseline), mText);
    }

    private float u(float units) {
        return units * mUnit;
    }

    /** Appends {@code v} with two decimals, without allocating. */
    private StringBuilder num(float v) {
        int hundredths = Math.round(v * 100);
        if (hundredths < 0) {
            mLabel.append('-');
            hundredths = -hundredths;
        }
        mLabel.append(hundredths / 100).append('.');
        if (hundredths % 100 < 10) {
            mLabel.append('0');
        }
        return mLabel.append(hundredths % 100);
    }
}
