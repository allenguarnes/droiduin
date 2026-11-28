package com.example.widgets;

import android.app.Activity;
import android.os.Bundle;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.Toast;

/**
 * Text toasts: one line (LENGTH_SHORT) and one long enough to be cut off at two lines with an
 * ellipsis (LENGTH_LONG, queued behind the first). This app targets API 35, so both are drawn
 * as SystemUI draws them, with the app's icon.
 */
public class ToastActivity extends Activity {
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(android.view.Gravity.CENTER); // clear of the action bar
        root.addView(button("Short toast", "Saved", Toast.LENGTH_SHORT));
        root.addView(button("Long toast", "A toast message long enough that it wraps past two"
                + " lines and is cut off with an ellipsis at the end of the second line",
                Toast.LENGTH_LONG));
        setContentView(root);
    }

    private Button button(String label, final String message, final int duration) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false); // tap-text matches the text as written
        b.setOnClickListener(v -> Toast.makeText(this, message, duration).show());
        return b;
    }
}
