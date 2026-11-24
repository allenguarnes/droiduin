package com.example.activities;

import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;

/**
 * Live phase only, on a Theme.Translucent.NoTitleBar theme: a 100 px square of its color at
 * the top left, the Activity below showing around it. Clicks on the square make it opaque
 * (setTranslucent(false)), then translucent again.
 */
public class TranslucentActivity extends LoggingActivity {
    private boolean mOpaque;

    @Override
    int color() {
        return 0xff30c060;
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        View square = new View(this);
        square.setBackgroundColor(color());
        square.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                mOpaque = !mOpaque;
                log("setTranslucent " + !mOpaque + " " + setTranslucent(!mOpaque));
            }
        });
        setContentView(square, new ViewGroup.LayoutParams(100, 100));
    }
}
