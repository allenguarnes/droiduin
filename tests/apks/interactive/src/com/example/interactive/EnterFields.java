package com.example.interactive;

import android.app.Activity;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.Log;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Enter in text fields (system property {@code interactive.enter}): four EditTexts whose input
 * types are set in code, as apps that build their views do: a password with
 * {@code actionDone} and an editor action listener, a password with {@code actionGo} and no
 * listener, plain text, and multi-line text. Each logs its text changes and focus (tag
 * {@code Enter}); the listener logs each call with its action id and key event.
 */
final class EnterFields {
    static final String TAG = "Enter";

    private EnterFields() {}

    static void show(Activity activity) {
        final LinearLayout column = new LinearLayout(activity);
        column.setOrientation(LinearLayout.VERTICAL);
        final int password = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD;
        final EditText done = field(activity, column, "done", password, EditorInfo.IME_ACTION_DONE);
        done.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView v, int actionId, KeyEvent e) {
                Log.d(TAG, "done action " + actionId + " "
                        + (e == null ? "null" : KeyEvent.keyCodeToString(e.getKeyCode()) + " "
                                + (e.getAction() == KeyEvent.ACTION_DOWN ? "down" : "up")));
                return true;
            }
        });
        field(activity, column, "go", password, EditorInfo.IME_ACTION_GO);
        field(activity, column, "plain", InputType.TYPE_CLASS_TEXT, 0);
        field(activity, column, "multi",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE, 0);
        activity.setContentView(column);
        done.requestFocus();
    }

    private static EditText field(Activity activity, LinearLayout column, final String name,
            int inputType, int imeOptions) {
        final EditText e = new EditText(activity);
        e.setInputType(inputType);
        e.setImeOptions(imeOptions);
        e.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {}

            @Override
            public void afterTextChanged(Editable s) {
                Log.d(TAG, name + " text " + s.toString().replace("\n", "\\n"));
            }
        });
        e.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override
            public void onFocusChange(View v, boolean hasFocus) {
                if (hasFocus) {
                    Log.d(TAG, name + " focused");
                }
            }
        });
        column.addView(e, new LinearLayout.LayoutParams(400, LinearLayout.LayoutParams.WRAP_CONTENT));
        return e;
    }
}
