package com.example.a11y;

import android.app.Activity;
import android.graphics.Color;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.Log;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.SeekBar;
import android.widget.TextView;

/**
 * The accessibility test app of tests/framework/a11y.sh: a title, a button, a check box, a
 * text field, an image with a description, a seek bar and a 200-row list. Logs clicks,
 * checked changes and text under the tag A11yTest; on a click, also the enabled accessibility
 * services (the AT-SPI listener's stand-in), and sends a content change for a virtual node
 * nothing has seen ({@link VirtualView}).
 */
public class MainActivity extends Activity {
    private static final String TAG = "A11yTest";

    /** The enabled services while an AT-SPI client listens: one, spoken, no touch exploration. */
    private void logServices() {
        android.view.accessibility.AccessibilityManager am =
                getSystemService(android.view.accessibility.AccessibilityManager.class);
        StringBuilder sb = new StringBuilder("services");
        for (android.accessibilityservice.AccessibilityServiceInfo info
                : am.getEnabledAccessibilityServiceList(
                        android.accessibilityservice.AccessibilityServiceInfo.FEEDBACK_ALL_MASK)) {
            sb.append(' ').append(info.getId())
                    .append(" spoken=").append((info.feedbackType
                            & android.accessibilityservice.AccessibilityServiceInfo.FEEDBACK_SPOKEN) != 0)
                    .append(" touch=").append((info.flags & android.accessibilityservice
                            .AccessibilityServiceInfo.FLAG_REQUEST_TOUCH_EXPLORATION_MODE) != 0);
        }
        Log.d(TAG, sb.toString());
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);

        TextView title = new TextView(this);
        title.setText(R.string.title);
        title.setAccessibilityHeading(true);
        root.addView(title);

        final VirtualView virtual = new VirtualView(this);
        Button button = new Button(this);
        button.setText("Press me");
        button.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Log.d(TAG, "clicked");
                logServices();
                virtual.changeUnseen();
            }
        });
        root.addView(button);
        root.addView(virtual, new LinearLayout.LayoutParams(48, 48));

        CheckBox box = new CheckBox(this);
        box.setText("Wi-Fi");
        box.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton b, boolean checked) {
                Log.d(TAG, "checked=" + checked);
            }
        });
        root.addView(box);

        EditText edit = new EditText(this);
        edit.setHint("Your name");
        edit.setText("Ada");
        edit.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                Log.d(TAG, "text=" + s);
            }
        });
        root.addView(edit);

        ImageView image = new ImageView(this);
        image.setContentDescription("Logo");
        image.setBackgroundColor(Color.BLUE);
        root.addView(image, new LinearLayout.LayoutParams(48, 48));

        SeekBar volume = new SeekBar(this);
        volume.setContentDescription("Volume");
        volume.setMax(100);
        volume.setProgress(30);
        root.addView(volume);

        String[] rows = new String[200];
        for (int i = 0; i < rows.length; i++) {
            rows[i] = "Row " + i;
        }
        ListView list = new ListView(this);
        list.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, rows));
        root.addView(list, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        setContentView(root);
        Log.d(TAG, "ready");
    }
}
