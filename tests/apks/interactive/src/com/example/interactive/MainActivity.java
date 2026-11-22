package com.example.interactive;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.Log;
import android.view.KeyEvent;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Manual input check: the Button counts clicks; key presses are echoed. With the system
 * property {@code interactive.clipboard} set, a focused EditText is added and clipboard
 * changes and the EditText's text are logged (tag {@code Clip}).
 */
public class MainActivity extends Activity {
    private TextView status;
    private int clicks;
    private final StringBuilder typed = new StringBuilder();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        status = (TextView) findViewById(R.id.status);
        findViewById(R.id.button).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                clicks++;
                status.setText("Clicked " + clicks + (clicks == 1 ? " time" : " times"));
                Log.d("Input", "click " + clicks);
            }
        });
        if (System.getProperty("interactive.clipboard") != null) {
            addClipboardCheck();
        }
    }

    private void addClipboardCheck() {
        final ClipboardManager cm =
                (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        cm.addPrimaryClipChangedListener(new ClipboardManager.OnPrimaryClipChangedListener() {
            @Override
            public void onPrimaryClipChanged() {
                ClipData clip = cm.getPrimaryClip();
                Log.d("Clip", "changed " + (clip == null ? "(none)"
                        : clip.getItemAt(0).coerceToText(MainActivity.this)));
            }
        });
        EditText edit = new EditText(this);
        edit.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {}

            @Override
            public void afterTextChanged(Editable s) {
                Log.d("Clip", "text " + s);
            }
        });
        ((LinearLayout) status.getParent()).addView(edit, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        edit.requestFocus();
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        Log.d("Input", "key " + KeyEvent.keyCodeToString(keyCode) + " repeat="
                + event.getRepeatCount() + " char=" + event.getUnicodeChar());
        int c = event.getUnicodeChar();
        if (keyCode == KeyEvent.KEYCODE_DEL && typed.length() > 0) {
            typed.setLength(typed.length() - 1);
        } else if (c >= 32) {
            typed.append((char) c);
        } else {
            return super.onKeyDown(keyCode, event);
        }
        status.setText("Typed: " + typed);
        return true;
    }
}
