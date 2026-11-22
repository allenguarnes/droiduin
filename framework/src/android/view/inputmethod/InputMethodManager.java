package android.view.inputmethod;

/**
 * The {@code input_method} service. Desktop text comes from the hardware keyboard as key
 * events to the focused view, so there is no input method: soft input never shows, cursor
 * and selection updates are dropped, and no editor is served an input connection.
 */
public final class InputMethodManager {
    private static final InputMethodManager INSTANCE = new InputMethodManager();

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
        throw new droiduin.NotImplemented("android.view.inputmethod.InputMethodManager#acceptStylusHandwritingDelegation(android.view.View,java.lang.String,java.util.concurrent.Executor,java.util.function.Consumer)");
    }
    public void acceptStylusHandwritingDelegation(android.view.View p0, String p1, int p2, java.util.concurrent.Executor p3, java.util.function.Consumer<java.lang.Boolean> p4) {
        throw new droiduin.NotImplemented("android.view.inputmethod.InputMethodManager#acceptStylusHandwritingDelegation(android.view.View,java.lang.String,int,java.util.concurrent.Executor,java.util.function.Consumer)");
    }
    public void dispatchKeyEventFromInputMethod(android.view.View p0, android.view.KeyEvent p1) {
        if (p0 != null) {
            p0.getRootView().dispatchKeyEvent(p1);
        }
    }
    public void displayCompletions(android.view.View p0, android.view.inputmethod.CompletionInfo[] p1) {
    }
    public android.view.inputmethod.InputMethodInfo getCurrentInputMethodInfo() {
        return null;
    }
    public android.view.inputmethod.InputMethodSubtype getCurrentInputMethodSubtype() {
        return null;
    }
    public java.util.List<android.view.inputmethod.InputMethodInfo> getEnabledInputMethodList() {
        return java.util.Collections.emptyList();
    }
    public java.util.List<android.view.inputmethod.InputMethodSubtype> getEnabledInputMethodSubtypeList(android.view.inputmethod.InputMethodInfo p0, boolean p1) {
        return java.util.Collections.emptyList();
    }
    public java.util.List<android.view.inputmethod.InputMethodInfo> getInputMethodList() {
        return java.util.Collections.emptyList();
    }
    public android.view.inputmethod.InputMethodSubtype getLastInputMethodSubtype() {
        return null;
    }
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
    public void invalidateInput(android.view.View p0) {
    }
    public boolean isAcceptingText() {
        return false;
    }
    /** Whether {@code view} is the editor input is served to: the focused text editor. */
    public boolean isActive(android.view.View p0) {
        return p0 != null && p0.hasFocus() && p0.onCheckIsTextEditor();
    }
    public boolean isActive() {
        return false;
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
    public void restartInput(android.view.View p0) {
    }
    public void sendAppPrivateCommand(android.view.View p0, String p1, android.os.Bundle p2) {
    }
    @Deprecated public void setAdditionalInputMethodSubtypes(String p0, android.view.inputmethod.InputMethodSubtype[] p1) {
        throw new droiduin.NotImplemented("android.view.inputmethod.InputMethodManager#setAdditionalInputMethodSubtypes(java.lang.String,android.view.inputmethod.InputMethodSubtype[])");
    }
    @Deprecated public boolean setCurrentInputMethodSubtype(android.view.inputmethod.InputMethodSubtype p0) {
        throw new droiduin.NotImplemented("android.view.inputmethod.InputMethodManager#setCurrentInputMethodSubtype(android.view.inputmethod.InputMethodSubtype)");
    }
    public void setExplicitlyEnabledInputMethodSubtypes(String p0, int[] p1) {
        throw new droiduin.NotImplemented("android.view.inputmethod.InputMethodManager#setExplicitlyEnabledInputMethodSubtypes(java.lang.String,int[])");
    }
    @Deprecated public void setInputMethod(android.os.IBinder p0, String p1) {
        throw new droiduin.NotImplemented("android.view.inputmethod.InputMethodManager#setInputMethod(android.os.IBinder,java.lang.String)");
    }
    @Deprecated public void setInputMethodAndSubtype(android.os.IBinder p0, String p1, android.view.inputmethod.InputMethodSubtype p2) {
        throw new droiduin.NotImplemented("android.view.inputmethod.InputMethodManager#setInputMethodAndSubtype(android.os.IBinder,java.lang.String,android.view.inputmethod.InputMethodSubtype)");
    }
    @Deprecated public boolean shouldOfferSwitchingToNextInputMethod(android.os.IBinder p0) {
        return false;
    }
    public void showInputMethodAndSubtypeEnabler(String p0) {
    }
    public void showInputMethodPicker() {
    }
    /** There is no soft keyboard: typing comes from the hardware keyboard as key events. */
    public boolean showSoftInput(android.view.View p0, int p1) {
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
        throw new droiduin.NotImplemented("android.view.inputmethod.InputMethodManager#startConnectionlessStylusHandwriting(android.view.View,android.view.inputmethod.CursorAnchorInfo,java.util.concurrent.Executor,android.view.inputmethod.ConnectionlessHandwritingCallback)");
    }
    public void startConnectionlessStylusHandwritingForDelegation(android.view.View p0, android.view.inputmethod.CursorAnchorInfo p1, java.util.concurrent.Executor p2, android.view.inputmethod.ConnectionlessHandwritingCallback p3) {
        throw new droiduin.NotImplemented("android.view.inputmethod.InputMethodManager#startConnectionlessStylusHandwritingForDelegation(android.view.View,android.view.inputmethod.CursorAnchorInfo,java.util.concurrent.Executor,android.view.inputmethod.ConnectionlessHandwritingCallback)");
    }
    public void startConnectionlessStylusHandwritingForDelegation(android.view.View p0, android.view.inputmethod.CursorAnchorInfo p1, String p2, java.util.concurrent.Executor p3, android.view.inputmethod.ConnectionlessHandwritingCallback p4) {
        throw new droiduin.NotImplemented("android.view.inputmethod.InputMethodManager#startConnectionlessStylusHandwritingForDelegation(android.view.View,android.view.inputmethod.CursorAnchorInfo,java.lang.String,java.util.concurrent.Executor,android.view.inputmethod.ConnectionlessHandwritingCallback)");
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
    public void updateCursorAnchorInfo(android.view.View p0, android.view.inputmethod.CursorAnchorInfo p1) {
    }
    public void updateExtractedText(android.view.View p0, int p1, android.view.inputmethod.ExtractedText p2) {
    }
    public void updateSelection(android.view.View p0, int p1, int p2, int p3, int p4) {
    }
    @Deprecated public void viewClicked(android.view.View p0) {
    }
}
