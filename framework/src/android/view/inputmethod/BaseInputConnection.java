package android.view.inputmethod;

public class BaseInputConnection implements android.view.inputmethod.InputConnection {
    private final android.view.View mTargetView;

    public BaseInputConnection(android.view.View p0, boolean p1) {
        mTargetView = p0;
    }
    public boolean beginBatchEdit() {
        return false;
    }
    public boolean clearMetaKeyStates(int p0) {
        return false;
    }
    public void closeConnection() {
    }
    public boolean commitCompletion(android.view.inputmethod.CompletionInfo p0) {
        return false;
    }
    public boolean commitContent(android.view.inputmethod.InputContentInfo p0, int p1, android.os.Bundle p2) {
        return false;
    }
    public boolean commitCorrection(android.view.inputmethod.CorrectionInfo p0) {
        return false;
    }
    public boolean commitText(CharSequence p0, int p1) {
        throw new droiduin.NotImplemented("android.view.inputmethod.BaseInputConnection#commitText(java.lang.CharSequence,int)");
    }
    public boolean deleteSurroundingText(int p0, int p1) {
        throw new droiduin.NotImplemented("android.view.inputmethod.BaseInputConnection#deleteSurroundingText(int,int)");
    }
    public boolean deleteSurroundingTextInCodePoints(int p0, int p1) {
        throw new droiduin.NotImplemented("android.view.inputmethod.BaseInputConnection#deleteSurroundingTextInCodePoints(int,int)");
    }
    public boolean endBatchEdit() {
        return false;
    }
    public boolean finishComposingText() {
        throw new droiduin.NotImplemented("android.view.inputmethod.BaseInputConnection#finishComposingText()");
    }
    public static int getComposingSpanEnd(android.text.Spannable p0) {
        throw new droiduin.NotImplemented("android.view.inputmethod.BaseInputConnection#getComposingSpanEnd(android.text.Spannable)");
    }
    public static int getComposingSpanStart(android.text.Spannable p0) {
        throw new droiduin.NotImplemented("android.view.inputmethod.BaseInputConnection#getComposingSpanStart(android.text.Spannable)");
    }
    public int getCursorCapsMode(int p0) {
        throw new droiduin.NotImplemented("android.view.inputmethod.BaseInputConnection#getCursorCapsMode(int)");
    }
    public android.text.Editable getEditable() {
        throw new droiduin.NotImplemented("android.view.inputmethod.BaseInputConnection#getEditable()");
    }
    public android.view.inputmethod.ExtractedText getExtractedText(android.view.inputmethod.ExtractedTextRequest p0, int p1) {
        throw new droiduin.NotImplemented("android.view.inputmethod.BaseInputConnection#getExtractedText(android.view.inputmethod.ExtractedTextRequest,int)");
    }
    public android.os.Handler getHandler() {
        return null;
    }
    public CharSequence getSelectedText(int p0) {
        throw new droiduin.NotImplemented("android.view.inputmethod.BaseInputConnection#getSelectedText(int)");
    }
    public android.view.inputmethod.SurroundingText getSurroundingText(int p0, int p1, int p2) {
        throw new droiduin.NotImplemented("android.view.inputmethod.BaseInputConnection#getSurroundingText(int,int,int)");
    }
    public CharSequence getTextAfterCursor(int p0, int p1) {
        throw new droiduin.NotImplemented("android.view.inputmethod.BaseInputConnection#getTextAfterCursor(int,int)");
    }
    public CharSequence getTextBeforeCursor(int p0, int p1) {
        throw new droiduin.NotImplemented("android.view.inputmethod.BaseInputConnection#getTextBeforeCursor(int,int)");
    }
    public boolean performContextMenuAction(int p0) {
        throw new droiduin.NotImplemented("android.view.inputmethod.BaseInputConnection#performContextMenuAction(int)");
    }
    public boolean performEditorAction(int p0) {
        throw new droiduin.NotImplemented("android.view.inputmethod.BaseInputConnection#performEditorAction(int)");
    }
    public boolean performPrivateCommand(String p0, android.os.Bundle p1) {
        return false;
    }
    public static final void removeComposingSpans(android.text.Spannable p0) {
        throw new droiduin.NotImplemented("android.view.inputmethod.BaseInputConnection#removeComposingSpans(android.text.Spannable)");
    }
    public boolean replaceText(int p0, int p1, CharSequence p2, int p3, android.view.inputmethod.TextAttribute p4) {
        throw new droiduin.NotImplemented("android.view.inputmethod.BaseInputConnection#replaceText(int,int,java.lang.CharSequence,int,android.view.inputmethod.TextAttribute)");
    }
    public boolean reportFullscreenMode(boolean p0) {
        return true;
    }
    public boolean requestCursorUpdates(int p0) {
        return false;
    }
    /** AOSP: the key goes to the target view's window as if typed on its keyboard. */
    public boolean sendKeyEvent(android.view.KeyEvent p0) {
        if (mTargetView != null) {
            mTargetView.getRootView().dispatchKeyEvent(p0);
        }
        return false;
    }
    public boolean setComposingRegion(int p0, int p1) {
        throw new droiduin.NotImplemented("android.view.inputmethod.BaseInputConnection#setComposingRegion(int,int)");
    }
    public static void setComposingSpans(android.text.Spannable p0) {
        throw new droiduin.NotImplemented("android.view.inputmethod.BaseInputConnection#setComposingSpans(android.text.Spannable)");
    }
    public boolean setComposingText(CharSequence p0, int p1) {
        throw new droiduin.NotImplemented("android.view.inputmethod.BaseInputConnection#setComposingText(java.lang.CharSequence,int)");
    }
    public boolean setSelection(int p0, int p1) {
        throw new droiduin.NotImplemented("android.view.inputmethod.BaseInputConnection#setSelection(int,int)");
    }
    public android.view.inputmethod.TextSnapshot takeSnapshot() {
        return null;
    }
}
