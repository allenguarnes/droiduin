package com.example.popup;

import android.app.Activity;
import android.graphics.Color;
import android.os.Bundle;
import android.util.Log;
import android.view.View;

/**
 * An opaque Activity (solid blue) started over the main one right after it showed a dialog
 * (-Dpopup.cover): Back finishes it, and the dialog must show and take input again.
 * {@link Translucent} is the same over a transparent window background, so the main Activity
 * stays started below it.
 */
public class CoverActivity extends Activity {
    private static final String TAG = "Popup";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        View v = new View(this);
        v.setBackgroundColor(this instanceof Translucent ? 0x400000ff : Color.BLUE);
        setContentView(v);
    }

    @Override
    protected void onResume() {
        super.onResume();
        Log.d(TAG, "cover resumed");
        if (System.getProperty("popup.cover", "").contains("finish")) {
            // Finishes before the main Activity's dialog drew its first frame.
            finish();
        }
    }

    /** On a translucent theme. */
    public static class Translucent extends CoverActivity {}
}
