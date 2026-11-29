package com.example.autofill.login;

import android.os.Bundle;
import android.widget.EditText;

/**
 * The same form, its password already typed (text the app set, not from its resources: the
 * fill request must leave it out); the fixture service locks its whole response for it.
 */
public class LockedActivity extends LoginActivity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        EditText password = findViewById(2);
        password.setText("typed-before");
    }
}
