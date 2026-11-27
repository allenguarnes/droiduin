package android.view.inputmethod;

/**
 * The {@code input_method} service, serving the desktop's input method (fcitx5, IBus, an
 * on-screen keyboard) through Wayland's {@code zwp_text_input_v3} ({@link TextInput}).
 *
 * <p>The served editor is the focused view of the focused window when it is a text editor
 * ({@link View#onCheckIsTextEditor}): window and view focus changes start input on it, and
 * {@link #restartInput} or {@link #showSoftInput} (what Compose calls when a text field gets
 * focus) start it again. Starting asks the view for its {@link InputConnection}
 * ({@link View#onCreateInputConnection}) and asks for cursor updates; an editor of
 * {@code TYPE_NULL} wants raw keys and is not served. The display then gets the content type
 * from {@link EditorInfo#inputType}, the text around the selection, and the cursor rectangle
 * from {@link #updateCursorAnchorInfo} (else the text layout, else the view bounds), again
 * after every {@link #updateSelection} or edit, once per main-loop turn. While text is
 * composing, the surrounding text is left as it was: the protocol's excludes the preedit.
 *
 * <p>The input method's edits ({@link #onTextInput}) go to the connection in one batch edit,
 * in the protocol's order: the old preedit goes when text is deleted, the deletion around the
 * selection, the committed text, then the new preedit as composing text with its cursor.
 * Key events keep working alongside (the compositor sends whatever the input method does not
 * take), and are all there is without the protocol.
 *
 * <p>The desktop's input method is the one Android input method apps see
 * ({@link droiduin.app.HostInputMethod}): the lists hold it, its subtypes are the desktop
 * keyboard's layouts and the current one is the active layout, the picker shows nothing
 * (there is nothing to pick), and requests to switch or change input methods or subtypes are
 * ignored as AOSP ignores them from an app that is not the input method. There is no stylus
 * handwriting either, so AOSP's answers for a device without it apply: handwriting is not
 * available, delegations report {@code false}, and connectionless handwriting reports
 * {@code CONNECTIONLESS_HANDWRITING_ERROR_UNSUPPORTED}.
 */
public final class InputMethodManager {
    private static final String TAG = "InputMethodManager";
    private static final InputMethodManager INSTANCE = new InputMethodManager();
    /** Text sent either side of the selection, UTF-16 units (the protocol takes 4000 bytes). */
    private static final int SURROUNDING_CHARS = 1000;

    /** The editor served, its connection and attributes; null when there is none. */
    private android.view.View mServedView;
    private InputConnection mConnection;
    private EditorInfo mEditorInfo;
    /** The connection holds composing text that came from the input method. */
    private boolean mComposing;
    /** The app's last cursor position, in its view's local px; null until it reports one. */
    private android.graphics.RectF mAnchorCursor;
    private android.graphics.Matrix mAnchorMatrix;
    private android.os.Handler mHandler;
    private boolean mUpdatePosted;
    private final Runnable mUpdate = new Runnable() {
        @Override
        public void run() {
            mUpdatePosted = false;
            sendState();
        }
    };
    private final Runnable mFocusCheck = new Runnable() {
        @Override
        public void run() {
            mFocusCheckPosted = false;
            final android.view.View root = mFocusRoot;
            mFocusRoot = null;
            if (root != null) {
                checkFocus(root);
            }
        }
    };
    private boolean mFocusCheckPosted;
    private android.view.View mFocusRoot;

    InputMethodManager() {
    }

    /** The process-wide (stateless) instance behind {@code Context.INPUT_METHOD_SERVICE}. */
    @droiduin.Internal
    public static InputMethodManager get() {
        return INSTANCE;
    }

    public static final int HANDWRITING_DELEGATE_FLAG_HOME_DELEGATOR_ALLOWED = 1;
    public static final int HIDE_IMPLICIT_ONLY = 1;
    public static final int HIDE_NOT_ALWAYS = 2;
    public static final int RESULT_HIDDEN = 3;
    public static final int RESULT_SHOWN = 2;
    public static final int RESULT_UNCHANGED_HIDDEN = 1;
    public static final int RESULT_UNCHANGED_SHOWN = 0;
    @Deprecated public static final int SHOW_FORCED = 2;
    public static final int SHOW_IMPLICIT = 1;
    public boolean acceptStylusHandwritingDelegation(android.view.View p0) {
        return false;
    }
    public boolean acceptStylusHandwritingDelegation(android.view.View p0, String p1) {
        return false;
    }
    public void acceptStylusHandwritingDelegation(android.view.View p0, String p1, java.util.concurrent.Executor p2, java.util.function.Consumer<java.lang.Boolean> p3) {
        acceptStylusHandwritingDelegation(p0, p1, 0, p2, p3);
    }
    public void acceptStylusHandwritingDelegation(android.view.View p0, String p1, int p2, java.util.concurrent.Executor p3, java.util.function.Consumer<java.lang.Boolean> p4) {
        java.util.Objects.requireNonNull(p1);
        java.util.Objects.requireNonNull(p0);
        java.util.Objects.requireNonNull(p3);
        java.util.Objects.requireNonNull(p4);
        p3.execute(() -> p4.accept(false)); // no stylus handwriting: delegation never starts
    }
    public void dispatchKeyEventFromInputMethod(android.view.View p0, android.view.KeyEvent p1) {
        if (p0 != null) {
            p0.getRootView().dispatchKeyEvent(p1);
        }
    }
    public void displayCompletions(android.view.View p0, android.view.inputmethod.CompletionInfo[] p1) {
    }
    public android.view.inputmethod.InputMethodInfo getCurrentInputMethodInfo() {
        return droiduin.app.HostInputMethod.info();
    }
    public android.view.inputmethod.InputMethodSubtype getCurrentInputMethodSubtype() {
        return droiduin.app.HostInputMethod.subtype();
    }
    public java.util.List<android.view.inputmethod.InputMethodInfo> getEnabledInputMethodList() {
        return getInputMethodList();
    }
    /**
     * The enabled subtypes of {@code p0} (null: the current input method): the desktop input
     * method's, one per keyboard layout; none of another input method. It has no auxiliary
     * subtypes.
     */
    public java.util.List<android.view.inputmethod.InputMethodSubtype> getEnabledInputMethodSubtypeList(android.view.inputmethod.InputMethodInfo p0, boolean p1) {
        java.util.List<InputMethodSubtype> out = new java.util.ArrayList<>();
        if (p0 == null || droiduin.app.HostInputMethod.ID.equals(p0.getId())) {
            out.addAll(droiduin.app.HostInputMethod.subtypes());
        }
        return out;
    }
    public java.util.List<android.view.inputmethod.InputMethodInfo> getInputMethodList() {
        java.util.List<InputMethodInfo> out = new java.util.ArrayList<>(1);
        out.add(droiduin.app.HostInputMethod.info());
        return out;
    }
    /** The subtype in use before the current one: none, there was never another. */
    public android.view.inputmethod.InputMethodSubtype getLastInputMethodSubtype() {
        return null;
    }
    /** None: the desktop input method has no auxiliary (shortcut) subtypes. */
    public java.util.Map<android.view.inputmethod.InputMethodInfo, java.util.List<android.view.inputmethod.InputMethodSubtype>> getShortcutInputMethodsAndSubtypes() {
        return java.util.Collections.emptyMap();
    }
    @Deprecated public void hideSoftInputFromInputMethod(android.os.IBinder p0, int p1) {
    }
    public boolean hideSoftInputFromWindow(android.os.IBinder p0, int p1) {
        return false;
    }
    @Deprecated public boolean hideSoftInputFromWindow(android.os.IBinder p0, int p1, android.os.ResultReceiver p2) {
        if (p2 != null) {
            p2.send(RESULT_UNCHANGED_HIDDEN, null);
        }
        return false;
    }
    @Deprecated public void hideStatusIcon(android.os.IBinder p0) {
    }
    /** The editor's state changed outside the connection: start input on it again. */
    public void invalidateInput(android.view.View p0) {
        restartInput(p0);
    }
    public boolean isAcceptingText() {
        return mConnection != null;
    }
    /** Whether {@code view} is the editor input is served to (or the focused text editor). */
    public boolean isActive(android.view.View p0) {
        return p0 != null && (p0 == mServedView || p0.hasFocus() && p0.onCheckIsTextEditor());
    }
    public boolean isActive() {
        return mServedView != null;
    }
    public boolean isConnectionlessStylusHandwritingAvailable() {
        return false;
    }
    public boolean isFullscreenMode() {
        return false;
    }
    public boolean isInputMethodSuppressingSpellChecker() {
        return false;
    }
    public boolean isStylusHandwritingAvailable() {
        return false;
    }
    @Deprecated public boolean isWatchingCursor(android.view.View p0) {
        return false;
    }
    public void prepareStylusHandwritingDelegation(android.view.View p0) {
    }
    public void prepareStylusHandwritingDelegation(android.view.View p0, String p1) {
    }
    /** Starts input on {@code view} again (it changed its editor attributes or content). */
    public void restartInput(android.view.View p0) {
        if (p0 != null && (p0 == mServedView || p0.hasWindowFocus() && p0.hasFocus())) {
            stopInput();
            startInput(p0);
        }
    }
    public void sendAppPrivateCommand(android.view.View p0, String p1, android.os.Bundle p2) {
    }
    @Deprecated public void setAdditionalInputMethodSubtypes(String p0, android.view.inputmethod.InputMethodSubtype[] p1) {
        // Only the input method that owns the id may add subtypes; the app is not one.
    }
    @Deprecated public boolean setCurrentInputMethodSubtype(android.view.inputmethod.InputMethodSubtype p0) {
        return false; // needs WRITE_SECURE_SETTINGS, which apps do not hold
    }
    public void setExplicitlyEnabledInputMethodSubtypes(String p0, int[] p1) {
        // Only the input method that owns the id may change them; the app is not one.
    }
    @Deprecated public void setInputMethod(android.os.IBinder p0, String p1) {
        // Ignored: only an input method's own token or WRITE_SECURE_SETTINGS may switch.
    }
    @Deprecated public void setInputMethodAndSubtype(android.os.IBinder p0, String p1, android.view.inputmethod.InputMethodSubtype p2) {
        // Ignored: only an input method's own token may switch.
    }
    @Deprecated public boolean shouldOfferSwitchingToNextInputMethod(android.os.IBinder p0) {
        return false;
    }
    public void showInputMethodAndSubtypeEnabler(String p0) {
    }
    public void showInputMethodPicker() {
    }
    /**
     * Starts input on {@code view} if it is not served yet. Whether a keyboard shows is the
     * desktop's choice (an on-screen keyboard follows text input focus), so this returns
     * false, as when no keyboard was shown.
     */
    public boolean showSoftInput(android.view.View p0, int p1) {
        if (p0 != null && p0 != mServedView && p0.hasWindowFocus() && p0.hasFocus()) {
            startInput(p0);
        }
        return false;
    }
    @Deprecated public boolean showSoftInput(android.view.View p0, int p1, android.os.ResultReceiver p2) {
        if (p2 != null) {
            p2.send(RESULT_UNCHANGED_HIDDEN, null);
        }
        return false;
    }
    @Deprecated public void showSoftInputFromInputMethod(android.os.IBinder p0, int p1) {
    }
    @Deprecated public void showStatusIcon(android.os.IBinder p0, String p1, int p2) {
    }
    public void startConnectionlessStylusHandwriting(android.view.View p0, android.view.inputmethod.CursorAnchorInfo p1, java.util.concurrent.Executor p2, android.view.inputmethod.ConnectionlessHandwritingCallback p3) {
        connectionlessUnsupported(p0, p2, p3);
    }
    public void startConnectionlessStylusHandwritingForDelegation(android.view.View p0, android.view.inputmethod.CursorAnchorInfo p1, java.util.concurrent.Executor p2, android.view.inputmethod.ConnectionlessHandwritingCallback p3) {
        connectionlessUnsupported(p0, p2, p3);
    }
    public void startConnectionlessStylusHandwritingForDelegation(android.view.View p0, android.view.inputmethod.CursorAnchorInfo p1, String p2, java.util.concurrent.Executor p3, android.view.inputmethod.ConnectionlessHandwritingCallback p4) {
        connectionlessUnsupported(p0, p3, p4);
    }
    /**
     * What AOSP's input method service answers when the input method does not support
     * connectionless handwriting: there is no stylus handwriting here.
     */
    private static void connectionlessUnsupported(android.view.View view,
            java.util.concurrent.Executor executor, ConnectionlessHandwritingCallback callback) {
        java.util.Objects.requireNonNull(view);
        java.util.Objects.requireNonNull(executor);
        java.util.Objects.requireNonNull(callback);
        executor.execute(() -> callback.onError(
                ConnectionlessHandwritingCallback.CONNECTIONLESS_HANDWRITING_ERROR_UNSUPPORTED));
    }
    public void startStylusHandwriting(android.view.View p0) {
    }
    @Deprecated public boolean switchToLastInputMethod(android.os.IBinder p0) {
        return false;
    }
    @Deprecated public boolean switchToNextInputMethod(android.os.IBinder p0, boolean p1) {
        return false;
    }
    @Deprecated public void toggleSoftInput(int p0, int p1) {
    }
    @Deprecated public void toggleSoftInputFromWindow(android.os.IBinder p0, int p1, int p2) {
    }
    @Deprecated public void updateCursor(android.view.View p0, int p1, int p2, int p3, int p4) {
    }
    /** The cursor of the served editor moved: its insertion marker is the cursor rectangle. */
    public void updateCursorAnchorInfo(android.view.View p0, android.view.inputmethod.CursorAnchorInfo p1) {
        if (p0 == null || p0 != mServedView || p1 == null) {
            return;
        }
        final float x = p1.getInsertionMarkerHorizontal();
        if (Float.isNaN(x)) {
            return;
        }
        mAnchorCursor = new android.graphics.RectF(x, p1.getInsertionMarkerTop(), x,
                p1.getInsertionMarkerBottom());
        mAnchorMatrix = p1.getMatrix();
        scheduleUpdate();
    }
    public void updateExtractedText(android.view.View p0, int p1, android.view.inputmethod.ExtractedText p2) {
        if (p0 != null && p0 == mServedView) {
            scheduleUpdate();
        }
    }
    /** The served editor's selection or composing region changed: tell the input method. */
    public void updateSelection(android.view.View p0, int p1, int p2, int p3, int p4) {
        if (p0 != null && p0 == mServedView) {
            mComposing = p3 >= 0 && p4 > p3;
            scheduleUpdate();
        }
    }

    // ---- serving the editor ----

    /**
     * Focus moved inside {@code root}'s window, or the window gained or lost focus: input goes
     * to its focused editor on the next main-loop turn (so a whole focus change has landed).
     */
    @droiduin.Internal
    public void focusChanged(android.view.View root) {
        mFocusRoot = root;
        if (!mFocusCheckPosted) {
            mFocusCheckPosted = true;
            handler().post(mFocusCheck);
        }
    }

    private void checkFocus(android.view.View root) {
        if (mServedView != null && !(mServedView.hasWindowFocus() && mServedView.hasFocus())) {
            stopInput();
        }
        final android.view.View focused = root.hasWindowFocus() ? root.findFocus() : null;
        if (focused != null && focused != mServedView) {
            stopInput();
            startInput(focused);
        }
    }

    private void startInput(android.view.View view) {
        if (!view.isAttachedToWindow() || !view.onCheckIsTextEditor()) {
            return;
        }
        final EditorInfo info = new EditorInfo();
        info.packageName = view.getContext().getPackageName();
        info.fieldId = view.getId();
        final InputConnection ic = view.onCreateInputConnection(info);
        if (ic == null || info.inputType == EditorInfo.TYPE_NULL) {
            return;
        }
        mServedView = view;
        mConnection = ic;
        mEditorInfo = info;
        mComposing = false;
        mAnchorCursor = null;
        mAnchorMatrix = null;
        if (android.util.Log.DIAGNOSTICS) {
            android.util.Log.d(TAG, "serving " + view.getClass().getName() + " inputType 0x"
                    + Integer.toHexString(info.inputType));
        }
        try {
            ic.requestCursorUpdates(
                    InputConnection.CURSOR_UPDATE_IMMEDIATE | InputConnection.CURSOR_UPDATE_MONITOR);
        } catch (RuntimeException e) {
            // Optional for the app; the layout or view bounds stand in.
        }
        scheduleUpdate();
    }

    private void stopInput() {
        final InputConnection ic = mConnection;
        if (ic == null) {
            return;
        }
        mServedView = null;
        mConnection = null;
        mEditorInfo = null;
        mComposing = false;
        handler().removeCallbacks(mUpdate);
        mUpdatePosted = false;
        try {
            ic.closeConnection();
        } finally {
            if (droiduin.display.TextInput.available()) {
                droiduin.display.TextInput.stop();
            }
        }
    }

    private void scheduleUpdate() {
        if (!mUpdatePosted) {
            mUpdatePosted = true;
            handler().post(mUpdate);
        }
    }

    private android.os.Handler handler() {
        if (mHandler == null) {
            mHandler = new android.os.Handler(android.os.Looper.getMainLooper());
        }
        return mHandler;
    }

    /** Sends the served editor's state to the display. */
    private void sendState() {
        final android.view.View view = mServedView;
        if (view == null || !droiduin.display.TextInput.available()) {
            return;
        }
        if (!view.isAttachedToWindow()) {
            stopInput();
            return;
        }
        final InputConnection ic = mConnection;
        String text = null;
        int selStart = 0;
        int selEnd = 0;
        if (!mComposing) {
            final CharSequence before = ic.getTextBeforeCursor(SURROUNDING_CHARS, 0);
            final CharSequence selected = ic.getSelectedText(0);
            final CharSequence after = ic.getTextAfterCursor(SURROUNDING_CHARS, 0);
            if (before != null && after != null) {
                selStart = before.length();
                selEnd = selStart + (selected != null ? selected.length() : 0);
                text = before.toString() + (selected != null ? selected : "") + after;
            }
        }
        droiduin.display.TextInput.serve(droiduin.display.TextInput.windowOf(view),
                mEditorInfo.inputType, mEditorInfo.imeOptions, text, selStart, selEnd,
                cursorRect(view));
    }

    /**
     * The cursor rectangle in window px: the app's insertion marker, else the text layout's
     * cursor (TextView), else the view's bounds.
     */
    private android.graphics.Rect cursorRect(android.view.View view) {
        final int[] inWindow = new int[2];
        view.getLocationInWindow(inWindow);
        final android.graphics.RectF r;
        if (mAnchorCursor != null) {
            // The matrix maps to screen coordinates; this window's are offset from those.
            final int[] onScreen = new int[2];
            view.getLocationOnScreen(onScreen);
            r = new android.graphics.RectF(mAnchorCursor);
            if (mAnchorMatrix != null) {
                mAnchorMatrix.mapRect(r);
            }
            r.offset(inWindow[0] - onScreen[0], inWindow[1] - onScreen[1]);
        } else if (view instanceof android.widget.TextView tv && tv.getLayout() != null
                && tv.getSelectionEnd() >= 0) {
            final android.text.Layout layout = tv.getLayout();
            final int offset = Math.min(tv.getSelectionEnd(), tv.getText().length());
            final int line = layout.getLineForOffset(offset);
            final float x = layout.getPrimaryHorizontal(offset) + tv.getTotalPaddingLeft()
                    - tv.getScrollX();
            final float top = layout.getLineTop(line) + tv.getTotalPaddingTop() - tv.getScrollY();
            final float bottom = layout.getLineBottom(line) + tv.getTotalPaddingTop()
                    - tv.getScrollY();
            r = new android.graphics.RectF(x, top, x, bottom);
            r.offset(inWindow[0], inWindow[1]);
        } else {
            r = new android.graphics.RectF(inWindow[0], inWindow[1],
                    inWindow[0] + view.getWidth(), inWindow[1] + view.getHeight());
        }
        return new android.graphics.Rect(Math.round(r.left), Math.round(r.top),
                Math.round(r.right), Math.round(r.bottom));
    }

    /**
     * An input method's edit for the editor served in display window {@code window} (one
     * {@code zwp_text_input_v3.done}, offsets and counts in UTF-16 units): on the main thread,
     * from the display. {@code preedit} null or empty removes the composing text; its cursor
     * ({@code cursorBegin}..{@code cursorEnd} in it) is -1 when hidden.
     */
    @droiduin.Internal
    public void onTextInput(int window, String preedit, int cursorBegin, int cursorEnd,
            String commit, int deleteBefore, int deleteAfter) {
        final InputConnection ic = mConnection;
        if (ic == null || droiduin.display.TextInput.windowOf(mServedView) != window) {
            return;
        }
        final boolean delete = deleteBefore > 0 || deleteAfter > 0;
        final boolean compose = preedit != null && !preedit.isEmpty();
        ic.beginBatchEdit();
        try {
            if (mComposing && (delete || !compose && commit == null)) {
                ic.setComposingText("", 1);
                mComposing = false;
            }
            if (delete) {
                ic.deleteSurroundingText(deleteBefore, deleteAfter);
            }
            if (commit != null) {
                ic.commitText(commit, 1);
                mComposing = false;
            }
            if (compose) {
                ic.setComposingText(preedit, 1);
                mComposing = true;
                if (cursorEnd >= 0 && cursorEnd < preedit.length()) {
                    moveIntoComposing(ic, preedit.length(), Math.max(cursorBegin, 0), cursorEnd);
                }
            }
        } finally {
            ic.endBatchEdit();
        }
        scheduleUpdate();
    }

    /** Puts the selection at {@code begin}..{@code end} of the composing text just set. */
    private static void moveIntoComposing(InputConnection ic, int length, int begin, int end) {
        final ExtractedText et = ic.getExtractedText(new ExtractedTextRequest(), 0);
        if (et == null || et.selectionEnd < 0) {
            return;
        }
        final int composingEnd = et.startOffset + et.selectionEnd;
        ic.setSelection(composingEnd - length + Math.min(begin, end), composingEnd - length + end);
    }
    @Deprecated public void viewClicked(android.view.View p0) {
    }
}
