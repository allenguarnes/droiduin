package com.example.textsel;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.Bundle;
import android.os.Handler;
import android.os.SystemClock;
import android.text.Editable;
import android.text.Layout;
import android.text.TextWatcher;
import android.util.Log;
import android.util.TypedValue;
import android.view.ActionMode;
import android.view.ContextThemeWrapper;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.Menu;
import android.view.MenuItem;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AbsListView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/**
 * Text selection and action modes (tests/framework/textsel.sh). Keys from the test drive the
 * touch-only gestures with touchscreen events the app sends its own window (a headless
 * compositor has no touch input): F1 long-presses "beta" in the selectable text, F2 taps the
 * end of the EditText, F3 taps the insertion handle, F5 long-presses the list's second row;
 * F4 logs the state, as does losing the window focus to a menu. The state lines list the
 * selection, the handle windows and the floating toolbar's or a menu's items with their
 * centers on screen (where the test clicks).
 */
public class MainActivity extends Activity {
    private static final String T = "TextSel";

    private TextView mSelectable;
    private EditText mEdit;
    private ListView mList;
    private TextView mDark;
    private boolean mDarkMenu;
    private final Handler mHandler = new Handler();

    /** A TextView that logs its selection changes. */
    private static final class Logged extends TextView {
        private final String mName;

        Logged(Context context, String name) {
            super(context);
            mName = name;
        }

        @Override
        protected void onSelectionChanged(int selStart, int selEnd) {
            super.onSelectionChanged(selStart, selEnd);
            Log.d(T, mName + " sel " + selStart + "-" + selEnd);
        }
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(16, 16, 16, 16);

        mSelectable = new Logged(this, "selectable");
        mSelectable.setTextSize(TypedValue.COMPLEX_UNIT_PX, 40);
        mSelectable.setText("alpha beta gamma");
        mSelectable.setTextIsSelectable(true);
        root.addView(mSelectable, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        mEdit = new EditText(this);
        mEdit.setTextSize(TypedValue.COMPLEX_UNIT_PX, 40);
        mEdit.setText("hello world");
        mEdit.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                Log.d(T, "edit text " + s);
            }
        });
        root.addView(mEdit, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        Button primary = new Button(this);
        primary.setText("Primary");
        primary.setOnClickListener(v -> startActionMode(new ActionMode.Callback() {
            @Override
            public boolean onCreateActionMode(ActionMode mode, Menu menu) {
                mode.setTitle("Picked");
                menu.add("Delete").setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);
                return true;
            }

            @Override
            public boolean onPrepareActionMode(ActionMode mode, Menu menu) {
                return false;
            }

            @Override
            public boolean onActionItemClicked(ActionMode mode, MenuItem item) {
                Log.d(T, "primary clicked " + item.getTitle());
                mode.finish();
                return true;
            }

            @Override
            public void onDestroyActionMode(ActionMode mode) {
                Log.d(T, "primary destroyed");
            }
        }));
        root.addView(primary);

        mList = new ListView(this);
        mList.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_list_item_1,
                new String[] {"one", "two", "three"}));
        mList.setChoiceMode(AbsListView.CHOICE_MODE_MULTIPLE_MODAL);
        mList.setMultiChoiceModeListener(new AbsListView.MultiChoiceModeListener() {
            @Override
            public void onItemCheckedStateChanged(ActionMode mode, int position, long id,
                    boolean checked) {
                mode.setTitle(mList.getCheckedItemCount() + " selected");
                Log.d(T, "modal checked " + position + " " + checked);
            }

            @Override
            public boolean onCreateActionMode(ActionMode mode, Menu menu) {
                menu.add("Share").setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);
                Log.d(T, "modal created type=" + mode.getType());
                return true;
            }

            @Override
            public boolean onPrepareActionMode(ActionMode mode, Menu menu) {
                return false;
            }

            @Override
            public boolean onActionItemClicked(ActionMode mode, MenuItem item) {
                return false;
            }

            @Override
            public void onDestroyActionMode(ActionMode mode) {
                Log.d(T, "modal destroyed");
            }
        });
        root.addView(mList, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // A dark view in the light Activity: its context menu takes the view's theme (AOSP
        // DecorView shows the popup with the view's context).
        mDark = new TextView(new ContextThemeWrapper(this, android.R.style.Theme_Material));
        mDark.setTextSize(TypedValue.COMPLEX_UNIT_PX, 40);
        mDark.setText("dark text");
        mDark.setTextIsSelectable(true);
        mDark.setOnCreateContextMenuListener((menu, v, info) -> mDarkMenu = true);
        root.addView(mDark, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        setContentView(root);

        ClipboardManager cm = getSystemService(ClipboardManager.class);
        cm.addPrimaryClipChangedListener(() -> {
            ClipData clip = cm.getPrimaryClip();
            Log.d(T, "clip " + (clip == null ? null : clip.getItemAt(0).getText()));
        });
        root.post(() -> Log.d(T, "ready selectable=" + bounds(mSelectable) + " edit="
                + bounds(mEdit) + " primary=" + bounds(primary) + " list=" + bounds(mList)
                + " dark=" + bounds(mDark)));
    }

    /** A menu or dialog took the window focus: what it shows. */
    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (!hasFocus) {
            final String what = mDarkMenu ? "dark" : "blur";
            mDarkMenu = false;
            mHandler.postDelayed(() -> logState(what), 300);
        }
    }

    @Override
    public void onActionModeStarted(ActionMode mode) {
        super.onActionModeStarted(mode);
        Log.d(T, "mode started type=" + mode.getType() + " " + mode.getClass().getName());
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        final int code = event.getKeyCode();
        if (code < KeyEvent.KEYCODE_F1 || code > KeyEvent.KEYCODE_F5) {
            return super.dispatchKeyEvent(event);
        }
        if (event.getAction() != KeyEvent.ACTION_UP) {
            return true;
        }
        switch (code) {
            case KeyEvent.KEYCODE_F1: {
                // "beta": offsets 6..10.
                final int[] at = textPoint(mSelectable, 8);
                touch(getWindow().getDecorView(), at[0], at[1], 800);
                mHandler.postDelayed(() -> logState("longpress"), 1500);
                break;
            }
            case KeyEvent.KEYCODE_F2: {
                final int[] at = textPoint(mEdit, mEdit.length());
                touch(getWindow().getDecorView(), at[0] + 4, at[1], 50);
                mHandler.postDelayed(() -> logState("tap"), 800);
                break;
            }
            case KeyEvent.KEYCODE_F3: {
                final View handle = findWindowView("InsertionHandleView");
                if (handle == null) {
                    Log.d(T, "no insertion handle");
                    break;
                }
                final int[] loc = new int[2];
                handle.getLocationInWindow(loc);
                touch(handle.getRootView(), loc[0] + handle.getWidth() / 2,
                        loc[1] + handle.getHeight() / 2, 50);
                mHandler.postDelayed(() -> logState("handle"), 1000);
                break;
            }
            case KeyEvent.KEYCODE_F4:
                logState("state");
                break;
            case KeyEvent.KEYCODE_F5: {
                final View row = mList.getChildAt(1);
                final int[] loc = new int[2];
                row.getLocationInWindow(loc);
                touch(getWindow().getDecorView(), loc[0] + 40, loc[1] + row.getHeight() / 2,
                        800);
                mHandler.postDelayed(() -> logState("modal"), 1500);
                break;
            }
            default:
                break;
        }
        return true;
    }

    /** The window point at the middle of the line of {@code offset}, at its horizontal place. */
    private static int[] textPoint(TextView view, int offset) {
        final Layout layout = view.getLayout();
        final int line = layout.getLineForOffset(offset);
        final int[] loc = new int[2];
        view.getLocationInWindow(loc);
        return new int[] {
            loc[0] + view.getTotalPaddingLeft() + (int) layout.getPrimaryHorizontal(offset),
            loc[1] + view.getTotalPaddingTop()
                    + (layout.getLineTop(line) + layout.getLineBottom(line)) / 2,
        };
    }

    /** A touchscreen press on {@code root} (window coordinates), released after {@code ms}. */
    private void touch(View root, int x, int y, long ms) {
        final long down = SystemClock.uptimeMillis();
        send(root, down, down, MotionEvent.ACTION_DOWN, x, y);
        mHandler.postDelayed(() -> send(root, down, SystemClock.uptimeMillis(),
                MotionEvent.ACTION_UP, x, y), ms);
    }

    private static void send(View root, long down, long time, int action, int x, int y) {
        final MotionEvent ev = MotionEvent.obtain(down, time, action, x, y, 0);
        ev.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        root.dispatchTouchEvent(ev);
        ev.recycle();
    }

    private static String bounds(View view) {
        final int[] loc = new int[2];
        view.getLocationOnScreen(loc);
        return "[" + loc[0] + "," + loc[1] + "][" + (loc[0] + view.getWidth()) + ","
                + (loc[1] + view.getHeight()) + "]";
    }

    private static String center(View view) {
        final int[] loc = new int[2];
        view.getLocationOnScreen(loc);
        return (loc[0] + view.getWidth() / 2) + "," + (loc[1] + view.getHeight() / 2);
    }

    /** The app's window root views, from the window manager (hidden API, by reflection). */
    @SuppressWarnings("unchecked")
    private static List<View> windows() {
        try {
            Class<?> global = Class.forName("android.view.WindowManagerGlobal");
            Object instance = global.getMethod("getInstance").invoke(null);
            Method views = global.getMethod("getWindowViews");
            return (List<View>) views.invoke(instance);
        } catch (ReflectiveOperationException e) {
            throw new RuntimeException(e);
        }
    }

    private View findWindowView(String classSuffix) {
        for (View root : windows()) {
            if (root == getWindow().getDecorView()) {
                continue;
            }
            View found = find(root, classSuffix);
            if (found != null && found.isShown()) {
                return found;
            }
        }
        return null;
    }

    private static View find(View view, String classSuffix) {
        if (view.getClass().getName().endsWith(classSuffix)) {
            return view;
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                View found = find(group.getChildAt(i), classSuffix);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static TextView findText(View view, String text) {
        if (view instanceof TextView && text.contentEquals(((TextView) view).getText())) {
            return (TextView) view;
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                TextView found = findText(group.getChildAt(i), text);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static void texts(View view, List<String> out) {
        if (!view.isShown()) {
            return;
        }
        if (view instanceof TextView && ((TextView) view).length() > 0) {
            out.add(((TextView) view).getText() + "@" + center(view));
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                texts(group.getChildAt(i), out);
            }
        }
    }

    private void logState(String what) {
        Log.d(T, what + " selectable=" + mSelectable.getSelectionStart() + "-"
                + mSelectable.getSelectionEnd() + " edit=" + mEdit.getSelectionStart() + "-"
                + mEdit.getSelectionEnd());
        final View bar = find(getWindow().getDecorView(), "ActionBarContextView");
        if (bar != null) {
            final List<String> items = new ArrayList<>();
            texts(bar, items);
            Log.d(T, what + " contextbar shown=" + bar.isShown() + " " + items);
        }
        for (View root : windows()) {
            if (root == getWindow().getDecorView()) {
                continue;
            }
            final View handle = find(root, "HandleView");
            if (handle != null) {
                Log.d(T, what + " handle " + handle.getClass().getSimpleName() + " shown="
                        + handle.isShown() + " at " + bounds(handle));
                continue;
            }
            final List<String> items = new ArrayList<>();
            texts(root, items);
            final boolean toolbar = root.findViewWithTag("floating_toolbar") != null;
            Log.d(T, what + (toolbar ? " toolbar " : " window ") + items);
            // A menu's item text color (an enabled item), to check against its background.
            final TextView all = toolbar ? null : findText(root, "Select all");
            if (all != null) {
                Log.d(T, what + " item color #" + Integer.toHexString(
                        all.getCurrentTextColor()));
            }
        }
    }
}
