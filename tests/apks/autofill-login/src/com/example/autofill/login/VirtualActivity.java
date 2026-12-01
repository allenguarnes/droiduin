package com.example.autofill.login;

import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.os.Bundle;
import android.text.InputType;
import android.util.Log;
import android.util.SparseArray;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewStructure;
import android.view.autofill.AutofillManager;
import android.view.autofill.AutofillValue;

/**
 * The login form as Jetpack Compose's semantics autofill reports it (ChatGPT's login): one
 * host view with no autofill id of its own for each field, its username and password fields
 * virtual children (ids 1 and 2, Compose's semantics ids) of its
 * {@code onProvideAutofillVirtualStructure}; a tap enters a field through
 * {@code notifyViewEntered(view, virtualId, rect)} with the field's bounds in window
 * coordinates (as Compose's rect manager gives them), values come back through
 * {@code autofill(SparseArray)} and are reported with {@code notifyValueChanged(view,
 * virtualId, value)}. Same geometry as {@link LoginActivity}: the fields at 200 and 248 dp
 * from the window's top, Sign in under them, which finishes the activity.
 */
public class VirtualActivity extends Activity {
    static final String TAG = "Login";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(new Form(this));
        AutofillManager afm = getSystemService(AutofillManager.class);
        Log.d(TAG, "autofill enabled " + afm.isEnabled());
        afm.registerCallback(new AutofillManager.AutofillCallback() {
            @Override
            public void onAutofillEvent(View view, int virtualId, int event) {
                Log.d(TAG, "autofill event " + Form.NAMES[virtualId] + " "
                        + (event == EVENT_INPUT_SHOWN ? "shown"
                                : event == EVENT_INPUT_HIDDEN ? "hidden" : "unavailable"));
            }
        });
    }

    /** Draws and hosts the virtual fields; 1 username, 2 password, 3 Sign in (not a field). */
    static final class Form extends View {
        static final String[] NAMES = {"", "username", "password"};
        private final float mDensity;
        private final String[] mValues = {"", "", ""};
        private final Paint mPaint = new Paint();
        private int mFocused;

        Form(Context context) {
            super(context);
            mDensity = context.getResources().getDisplayMetrics().density;
            setImportantForAutofill(IMPORTANT_FOR_AUTOFILL_YES);
        }

        /** Field {@code i}'s bounds in this view (0 at the window's top). */
        private Rect bounds(int i) {
            int top = (int) ((200 + 48 * (i - 1)) * mDensity);
            return new Rect(0, top, (int) (400 * mDensity), top + (int) (48 * mDensity));
        }

        private AutofillManager afm() {
            return getContext().getSystemService(AutofillManager.class);
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            if (e.getActionMasked() != MotionEvent.ACTION_UP) {
                return true;
            }
            for (int i = 1; i <= 3; i++) {
                if (!bounds(i).contains((int) e.getX(), (int) e.getY())) {
                    continue;
                }
                if (i == 3) {
                    Log.d(TAG, "sign in");
                    ((Activity) getContext()).finish();
                    return true;
                }
                if (mFocused != 0 && mFocused != i) {
                    afm().notifyViewExited(this, mFocused);
                }
                mFocused = i;
                Log.d(TAG, "focus " + NAMES[i] + " true");
                int[] at = new int[2];
                getLocationInWindow(at);
                Rect r = bounds(i);
                r.offset(at[0], at[1]);
                afm().notifyViewEntered(this, i, r);
            }
            return true;
        }

        @Override
        public void onProvideAutofillVirtualStructure(ViewStructure structure, int flags) {
            structure.setClassName("androidx.compose.ui.platform.AndroidComposeView");
            int index = structure.addChildCount(2);
            for (int i = 1; i <= 2; i++) {
                ViewStructure child = structure.newChild(index + i - 1);
                child.setAutofillId(structure.getAutofillId(), i);
                child.setClassName("android.widget.EditText");
                child.setAutofillType(AUTOFILL_TYPE_TEXT);
                child.setAutofillHints(new String[] {i == 1 ? AUTOFILL_HINT_USERNAME
                        : AUTOFILL_HINT_PASSWORD});
                child.setInputType(i == 1 ? InputType.TYPE_CLASS_TEXT
                        : InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
                child.setDataIsSensitive(i == 2);
                child.setAutofillValue(AutofillValue.forText(mValues[i]));
                child.setFocused(mFocused == i);
                child.setVisibility(VISIBLE);
                Rect r = bounds(i);
                child.setDimens(r.left, r.top, 0, 0, r.width(), r.height());
            }
        }

        @Override
        public void autofill(SparseArray<AutofillValue> values) {
            for (int j = 0; j < values.size(); j++) {
                int i = values.keyAt(j);
                AutofillValue v = values.valueAt(j);
                if (i < 1 || i > 2 || v == null || !v.isText()) {
                    continue;
                }
                mValues[i] = v.getTextValue().toString();
                Log.d(TAG, NAMES[i] + "=" + mValues[i]);
                afm().notifyValueChanged(this, i, v);
            }
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            canvas.drawColor(Color.WHITE);
            mPaint.setTextSize(20 * mDensity);
            for (int i = 1; i <= 3; i++) {
                Rect r = bounds(i);
                mPaint.setColor(i == mFocused ? Color.BLUE : Color.LTGRAY);
                canvas.drawRect(r.left, r.bottom - 2 * mDensity, r.right, r.bottom, mPaint);
                mPaint.setColor(Color.BLACK);
                String text = i == 3 ? "Sign in" : mValues[i].isEmpty() ? NAMES[i]
                        : i == 2 ? mValues[i].replaceAll(".", "*") : mValues[i];
                canvas.drawText(text, r.left + 8 * mDensity, r.bottom - 14 * mDensity, mPaint);
            }
        }
    }
}
