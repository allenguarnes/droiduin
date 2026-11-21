package com.example.interactive;

import android.app.Activity;
import android.os.Bundle;
import android.util.Log;
import android.view.KeyEvent;
import android.view.View;
import android.widget.TextView;

/** Manual input check: the Button counts clicks; key presses are echoed. */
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
