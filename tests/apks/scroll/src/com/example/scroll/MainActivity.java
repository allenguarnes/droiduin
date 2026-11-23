package com.example.scroll;

import android.app.Activity;
import android.os.Bundle;
import android.util.Log;
import android.view.MotionEvent;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;

/**
 * A ScrollView holding a Top button, a spacer two windows tall and a Hidden button below the
 * fold; each button logs its tap. With -Dscroll.crash=1 the ScrollView throws on a mouse-wheel
 * scroll (for the explorer check).
 */
public class MainActivity extends Activity {
    private static final String TAG = "Scroll";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        final boolean crash = System.getProperty("scroll.crash") != null;
        ScrollView scroll = new ScrollView(this) {
            @Override
            public boolean onGenericMotionEvent(MotionEvent event) {
                if (crash && event.getAction() == MotionEvent.ACTION_SCROLL) {
                    throw new IllegalStateException("planted scroll crash");
                }
                return super.onGenericMotionEvent(event);
            }
        };
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        column.addView(button("Top"));
        View spacer = new View(this);
        column.addView(spacer, new LinearLayout.LayoutParams(1,
                2 * getResources().getDisplayMetrics().heightPixels));
        column.addView(button(getString(R.string.hidden)));
        scroll.addView(column);
        setContentView(scroll);
    }

    private Button button(final String text) {
        Button b = new Button(this);
        b.setText(text);
        b.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Log.d(TAG, text + " tapped");
            }
        });
        return b;
    }
}
