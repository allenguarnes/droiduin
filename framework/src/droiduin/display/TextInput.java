package droiduin.display;

import android.view.View;
import android.view.ViewParent;

import droiduin.view.ViewRoot;

/**
 * The display side of input methods ({@code zwp_text_input_v3}, Rust
 * {@code display/text_input.rs}) for {@link android.view.inputmethod.InputMethodManager}: it
 * names the editor being served, with its surrounding text and cursor rectangle, and gets the
 * input method's edits back on the main thread
 * ({@code InputMethodManager.onTextInput}). Without a display or the protocol, nothing is
 * sent and text keeps arriving as key events only. Main thread only.
 */
public final class TextInput {
    private TextInput() {}

    /** Whether the compositor offers input methods. */
    public static boolean available() {
        return Bridge.textInputAvailable();
    }

    /** The id of the surface drawing {@code view}'s window, or -1 (headless, not shown). */
    public static int windowOf(View view) {
        ViewParent parent = view.getRootView().getParent();
        return parent instanceof ViewRoot root ? Bridge.windowIdOf(root) : -1;
    }

    /**
     * Serves the editor in window {@code window} (see {@link #windowOf}): its {@code inputType}
     * and {@code imeOptions}, {@code text} around its selection ({@code selStart} to
     * {@code selEnd}, offsets in it; null keeps the last), and the cursor rectangle in window
     * px ({@code rect} null keeps the last).
     */
    public static void serve(int window, int inputType, int imeOptions, String text,
            int selStart, int selEnd, android.graphics.Rect rect) {
        if (window < 0) {
            return;
        }
        if (rect != null) {
            Bridge.setTextInput(window, inputType, imeOptions, text, selStart, selEnd, rect.left,
                    rect.top, rect.width(), rect.height());
        } else {
            Bridge.setTextInput(window, inputType, imeOptions, text, selStart, selEnd, 0, 0, -1,
                    -1);
        }
    }

    /** No editor is served any more. */
    public static void stop() {
        Bridge.setTextInput(-1, 0, 0, null, 0, 0, 0, 0, -1, -1);
    }
}
