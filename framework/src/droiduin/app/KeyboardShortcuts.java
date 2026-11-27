package droiduin.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.StyleSpan;
import android.view.KeyEvent;
import android.view.KeyboardShortcutGroup;
import android.view.KeyboardShortcutInfo;
import android.view.Window;
import java.util.ArrayList;
import java.util.List;

/**
 * The keyboard shortcuts helper ({@code Activity.requestShowKeyboardShortcuts}): Android's
 * SystemUI asks the focused window for its groups ({@code Window.Callback
 * .onProvideKeyboardShortcuts}) and lists them; here a dialog in the app's window does.
 */
public final class KeyboardShortcuts {
    private KeyboardShortcuts() {}

    /** Shows the helper for {@code activity}; returns the dialog to dismiss later. */
    public static AlertDialog show(Activity activity) {
        List<KeyboardShortcutGroup> groups = new ArrayList<>();
        Window.Callback callback = activity.getWindow().getCallback();
        (callback != null ? callback : activity).onProvideKeyboardShortcuts(groups, null, -1);
        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle("Keyboard shortcuts")
                .setMessage(text(groups))
                .setPositiveButton(android.R.string.ok, null)
                .create();
        dialog.show();
        return dialog;
    }

    /** One bold line per group label, then one "Ctrl+N  Label" line per shortcut. */
    public static CharSequence text(List<KeyboardShortcutGroup> groups) {
        SpannableStringBuilder b = new SpannableStringBuilder();
        for (KeyboardShortcutGroup g : groups) {
            if (g.getLabel() != null) {
                if (b.length() > 0) {
                    b.append('\n');
                }
                int start = b.length();
                b.append(g.getLabel());
                b.setSpan(new StyleSpan(android.graphics.Typeface.BOLD), start, b.length(),
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                b.append('\n');
            }
            for (KeyboardShortcutInfo i : g.getItems()) {
                b.append(keys(i)).append("    ").append(i.getLabel()).append('\n');
            }
        }
        if (b.length() == 0) {
            return "This app has no keyboard shortcuts.";
        }
        return b.subSequence(0, b.length() - 1);
    }

    /** The key combination of {@code i}, e.g. {@code Ctrl+Shift+N}. */
    private static String keys(KeyboardShortcutInfo i) {
        StringBuilder s = new StringBuilder();
        int m = i.getModifiers();
        if ((m & KeyEvent.META_CTRL_ON) != 0) s.append("Ctrl+");
        if ((m & KeyEvent.META_ALT_ON) != 0) s.append("Alt+");
        if ((m & KeyEvent.META_SHIFT_ON) != 0) s.append("Shift+");
        if ((m & KeyEvent.META_META_ON) != 0) s.append("Meta+");
        if ((m & KeyEvent.META_SYM_ON) != 0) s.append("Sym+");
        if ((m & KeyEvent.META_FUNCTION_ON) != 0) s.append("Fn+");
        if (i.getBaseCharacter() != Character.MIN_VALUE) {
            s.append(Character.toUpperCase(i.getBaseCharacter()));
        } else {
            // KEYCODE_PAGE_DOWN: "Page down".
            String name = KeyEvent.keyCodeToString(i.getKeycode());
            name = (name.startsWith("KEYCODE_") ? name.substring(8) : name).replace('_', ' ');
            s.append(name.charAt(0)).append(name.substring(1).toLowerCase(java.util.Locale.ROOT));
        }
        return s.toString();
    }
}
