package com.example.calc;

import android.app.Activity;
import android.graphics.Paint;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.TextView;

/**
 * A calculator: the keypad's keys call {@link #onKey}, and the keyboard
 * types digits, {@code + - * /}, {@code .} and {@code %}; Enter or {@code =} evaluates,
 * Backspace deletes and Escape clears (handled, so it doesn't close the window). With the
 * system property {@code calc.script}, {@link SelfTest} drives it once the window is up.
 */
public class MainActivity extends Activity {
    static final String TAG = "Calc";

    private final Calculator mCalc = new Calculator();
    private TextView mDisplay;
    private TextView mExpression;
    private float mDisplaySizePx;
    private final Paint mMeasure = new Paint(Paint.ANTI_ALIAS_FLAG);
    private int mFittedWidth;
    /** False lets Escape go unhandled, so the framework falls back to Back (SelfTest). */
    boolean mEscapeClears = true;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        mDisplay = (TextView) findViewById(R.id.display);
        mExpression = (TextView) findViewById(R.id.expression);
        mDisplaySizePx = mDisplay.getTextSize();
        final View.OnClickListener onKey = new View.OnClickListener() {
            @Override
            public void onClick(View key) {
                onKey(key);
            }
        };
        final ViewGroup keypad = (ViewGroup) findViewById(R.id.keypad);
        for (int i = 0; i < keypad.getChildCount(); i++) {
            keypad.getChildAt(i).setOnClickListener(onKey);
        }
        mMeasure.setTextSize(mDisplaySizePx);
        // Refit the result to a new width after a resize (the Activity is not recreated).
        mDisplay.getViewTreeObserver().addOnGlobalLayoutListener(
                new ViewTreeObserver.OnGlobalLayoutListener() {
                    @Override
                    public void onGlobalLayout() {
                        if (mDisplay.getWidth() != mFittedWidth) {
                            update();
                        }
                    }
                });
        String script = System.getProperty("calc.script");
        if (script != null) {
            new SelfTest(this, script).start();
        }
    }

    /** A keypad key was clicked. */
    private void onKey(View key) {
        final int id = key.getId();
        if (id == R.id.clear) {
            mCalc.clear();
        } else if (id == R.id.backspace) {
            mCalc.backspace();
        } else if (id == R.id.percent) {
            mCalc.percent();
        } else if (id == R.id.negate) {
            mCalc.negate();
        } else if (id == R.id.point) {
            mCalc.point();
        } else if (id == R.id.equals) {
            mCalc.equals();
        } else if (id == R.id.add) {
            mCalc.operator(Calculator.ADD);
        } else if (id == R.id.subtract) {
            mCalc.operator(Calculator.SUBTRACT);
        } else if (id == R.id.multiply) {
            mCalc.operator(Calculator.MULTIPLY);
        } else if (id == R.id.divide) {
            mCalc.operator(Calculator.DIVIDE);
        } else {
            // A digit key: its label is the digit.
            mCalc.digit(((TextView) key).getText().charAt(0));
        }
        update();
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (!handleKey(keyCode, event)) {
            return super.onKeyDown(keyCode, event);
        }
        update();
        return true;
    }

    private boolean handleKey(int keyCode, KeyEvent event) {
        switch (keyCode) {
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_NUMPAD_ENTER:
            case KeyEvent.KEYCODE_NUMPAD_EQUALS:
                mCalc.equals();
                return true;
            case KeyEvent.KEYCODE_DEL:
                mCalc.backspace();
                return true;
            case KeyEvent.KEYCODE_ESCAPE:
                if (!mEscapeClears) {
                    return false;
                }
                mCalc.clear();
                return true;
            case KeyEvent.KEYCODE_CLEAR:
                mCalc.clear();
                return true;
            default:
                break;
        }
        final int c = event.getUnicodeChar();
        if (c >= '0' && c <= '9') {
            mCalc.digit((char) c);
        } else if (c == '.' || c == ',') {
            mCalc.point();
        } else if (c == '+') {
            mCalc.operator(Calculator.ADD);
        } else if (c == '-') {
            mCalc.operator(Calculator.SUBTRACT);
        } else if (c == '*' || c == 'x') {
            mCalc.operator(Calculator.MULTIPLY);
        } else if (c == '/') {
            mCalc.operator(Calculator.DIVIDE);
        } else if (c == '%') {
            mCalc.percent();
        } else if (c == '=') {
            mCalc.equals();
        } else {
            return false;
        }
        return true;
    }

    /** Shows the state; long numbers shrink to fit the display's width. */
    private void update() {
        final String text = mCalc.display();
        mExpression.setText(mCalc.expression());
        mFittedWidth = mDisplay.getWidth();
        final float available = mDisplay.getWidth() - mDisplay.getPaddingLeft()
                - mDisplay.getPaddingRight();
        float size = mDisplaySizePx;
        final float width = mMeasure.measureText(text);
        if (available > 0 && width > available) {
            size = Math.max(size * available / width, mDisplaySizePx / 3);
        }
        if (size != mDisplay.getTextSize()) {
            mDisplay.setTextSize(TypedValue.COMPLEX_UNIT_PX, size);
        }
        mDisplay.setText(text);
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        android.util.Log.d(TAG, "onBackPressed");
        super.onBackPressed();
    }

    String displayText() {
        return mDisplay.getText().toString();
    }

    String expressionText() {
        return mExpression.getText().toString();
    }
}
