package com.example.interactive;

import android.app.Activity;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.Log;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;

/**
 * {@code interactive.cover}: a full-size application window over the Activity, added through
 * the WindowManager as Telegram adds its photo viewer and story editor (tag {@code Cover}).
 * With the value {@code alt} it has Telegram's photo viewer attributes (type 99,
 * {@code FLAG_ALT_FOCUSABLE_IM}) and its story editor's EditText setup (an input type of a bare
 * flag, class {@code TYPE_NULL}, which still takes typed keys), else {@code FLAG_NOT_FOCUSABLE}. The window is blue with an
 * EditText across its top; the Edit button (content 20,200, 160x80) clears the flag with
 * {@code updateViewLayout} and focuses the EditText, whose text is logged; the Close view
 * (content 240,200, 160x80) removes the window on its press, before the release; the Hide
 * button (content 20,600, 160x80) hides the window's root view ({@code View.GONE}), which
 * then takes neither touches nor keys.
 */
final class CoverWindow {
    private CoverWindow() {}

    static void show(final Activity activity, boolean alt) {
        final WindowManager wm = activity.getWindowManager();
        final FrameLayout root = new FrameLayout(activity);
        root.setBackgroundColor(0xff3050a0);
        final EditText edit = new EditText(activity);
        edit.setBackgroundColor(0xffffffff);
        if (alt) {
            edit.setInputType(InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        }
        edit.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {}

            @Override
            public void afterTextChanged(Editable s) {
                Log.d("Cover", "text " + s);
            }
        });
        root.addView(edit, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP));
        final WindowManager.LayoutParams params = new WindowManager.LayoutParams();
        params.width = WindowManager.LayoutParams.MATCH_PARENT;
        params.height = WindowManager.LayoutParams.MATCH_PARENT;
        params.gravity = Gravity.TOP | Gravity.LEFT;
        params.format = android.graphics.PixelFormat.TRANSLUCENT;
        final int unfocusable;
        if (alt) {
            params.type = WindowManager.LayoutParams.LAST_APPLICATION_WINDOW;
            unfocusable = WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM;
            params.flags = 0x80000000 | WindowManager.LayoutParams.FLAG_LAYOUT_INSET_DECOR
                    | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | unfocusable;
        } else {
            params.type = WindowManager.LayoutParams.TYPE_APPLICATION;
            unfocusable = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
            params.flags = WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                    | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS | unfocusable;
        }
        Button editButton = new Button(activity);
        editButton.setText("Edit");
        editButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                params.flags &= ~unfocusable;
                wm.updateViewLayout(root, params);
                edit.requestFocus();
                Log.d("Cover", "focusable");
            }
        });
        root.addView(editButton, box(20, 200));
        View close = new View(activity);
        close.setBackgroundColor(0xffa03030);
        close.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View v, MotionEvent event) {
                if (event.getActionMasked() == MotionEvent.ACTION_DOWN
                        && root.getParent() != null) {
                    wm.removeView(root);
                    Log.d("Cover", "removed");
                }
                return true;
            }
        });
        root.addView(close, box(240, 200));
        Button hide = new Button(activity);
        hide.setText("Hide");
        hide.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                root.setVisibility(View.GONE);
                Log.d("Cover", "hidden");
            }
        });
        root.addView(hide, box(20, 600));
        wm.addView(root, params);
        Log.d("Cover", "shown");
    }

    private static FrameLayout.LayoutParams box(int x, int y) {
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(160, 80);
        lp.leftMargin = x;
        lp.topMargin = y;
        return lp;
    }
}
