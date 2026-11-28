package com.example.prompt;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.util.Log;
import android.view.KeyEvent;
import android.view.View;

/**
 * The app's full window: a solid color; logs its size; the A key (or the int extra
 * "promptAfter" ms after it is created) opens the prompt over it.
 */
public class MainActivity extends Activity {
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        final View content = new View(this);
        content.setBackgroundColor(0xff3366cc);
        content.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override
            public void onLayoutChange(View v, int l, int t, int r, int b, int ol, int ot,
                    int or, int ob) {
                if (r - l != or - ol || b - t != ob - ot) {
                    float d = getResources().getDisplayMetrics().density;
                    Log.d("Main", "size " + Math.round((r - l) / d) + "x"
                            + Math.round((b - t) / d) + " dp");
                }
            }
        });
        setContentView(content);
        final int promptAfter = getIntent().getIntExtra("promptAfter", 0);
        if (promptAfter > 0) {
            content.postDelayed(new Runnable() {
                @Override
                public void run() {
                    openPrompt();
                }
            }, promptAfter);
        }
    }

    private void openPrompt() {
        startActivity(new Intent(this, PromptActivity.class).putExtra("fromApp", true));
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_A) {
            openPrompt();
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }
}
