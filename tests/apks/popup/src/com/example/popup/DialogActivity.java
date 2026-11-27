package com.example.popup;

import android.app.Activity;
import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * A dialog-themed Activity (Theme.Material.Light.Dialog): it floats over the Activity that
 * started it, wraps its content, is centered and dims what is behind it. Logs its window's
 * size and screen place once laid out, a click on its button, and its destruction (a press
 * outside it finishes it: the dialog themes close on a touch outside).
 */
public class DialogActivity extends Activity {
    private static final String TAG = "Popup";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        final LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        TextView text = new TextView(this);
        text.setText("Dialog activity");
        column.addView(text);
        Button button = new Button(this);
        button.setText("Inside");
        button.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Log.d(TAG, "dialog activity click");
            }
        });
        column.addView(button);
        setContentView(column);
        final View decor = getWindow().getDecorView();
        decor.getViewTreeObserver().addOnGlobalLayoutListener(
                new android.view.ViewTreeObserver.OnGlobalLayoutListener() {
                    @Override
                    public void onGlobalLayout() {
                        decor.getViewTreeObserver().removeOnGlobalLayoutListener(this);
                        int[] at = new int[2];
                        decor.getLocationOnScreen(at);
                        int[] button = new int[2];
                        column.getChildAt(1).getLocationOnScreen(button);
                        Log.d(TAG, "dialog activity " + decor.getWidth() + "x" + decor.getHeight()
                                + " at " + at[0] + "," + at[1] + " button " + button[0] + ","
                                + button[1] + " " + column.getChildAt(1).getWidth() + "x"
                                + column.getChildAt(1).getHeight());
                    }
                });
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        Log.d(TAG, "dialog activity destroyed");
    }
}
