package com.example.autofill.login;

import android.app.Activity;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.Log;
import android.view.View;
import android.view.autofill.AutofillManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;

/**
 * A username field 200 dp below the window's top, a password field under it and a Sign in
 * button under that, each 48 dp tall and 400 dp wide; logs focus and text changes and the
 * autofill events of its fields.
 */
public class LoginActivity extends Activity {
    static final String TAG = "Login";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        float d = getResources().getDisplayMetrics().density;
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        // Well below the window's caption bar, which cage shows over the content's top.
        root.setPadding(0, (int) (200 * d), 0, 0);
        EditText username = field("username", View.AUTOFILL_HINT_USERNAME,
                InputType.TYPE_CLASS_TEXT);
        username.setId(1);
        EditText password = field("password", View.AUTOFILL_HINT_PASSWORD,
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        password.setId(2);
        Button signIn = new Button(this);
        signIn.setText("Sign in");
        signIn.setOnClickListener(v -> {
            Log.d(TAG, "sign in");
            finish();
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams((int) (400 * d),
                (int) (48 * d));
        root.addView(username, lp);
        root.addView(password, lp);
        root.addView(signIn, lp);
        setContentView(root);
        AutofillManager afm = getSystemService(AutofillManager.class);
        Log.d(TAG, "autofill enabled " + afm.isEnabled());
        afm.registerCallback(new AutofillManager.AutofillCallback() {
            @Override
            public void onAutofillEvent(View view, int event) {
                Log.d(TAG, "autofill event " + view.getTag() + " " + (event == EVENT_INPUT_SHOWN
                        ? "shown" : event == EVENT_INPUT_HIDDEN ? "hidden" : "unavailable"));
            }
        });
    }

    private EditText field(String name, String hint, int inputType) {
        EditText e = new EditText(this);
        e.setTag(name);
        e.setHint(name);
        e.setSingleLine(true);
        e.setInputType(inputType);
        e.setAutofillHints(hint);
        e.setOnFocusChangeListener((v, focused) -> Log.d(TAG, "focus " + name + " " + focused));
        e.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {}

            @Override
            public void afterTextChanged(Editable s) {
                Log.d(TAG, name + "=" + s);
            }
        });
        return e;
    }
}
