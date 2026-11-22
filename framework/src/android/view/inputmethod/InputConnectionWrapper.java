package android.view.inputmethod;

/** Passes every call to its target connection (AOSP). */
public class InputConnectionWrapper implements android.view.inputmethod.InputConnection {
    private InputConnection mTarget;
    private final boolean mMutable;

    public InputConnectionWrapper(android.view.inputmethod.InputConnection p0, boolean p1) {
        mTarget = p0;
        mMutable = p1;
    }
    public boolean beginBatchEdit() {
        return mTarget.beginBatchEdit();
    }
    public boolean clearMetaKeyStates(int p0) {
        return mTarget.clearMetaKeyStates(p0);
    }
    public void closeConnection() {
        mTarget.closeConnection();
    }
    public boolean commitCompletion(android.view.inputmethod.CompletionInfo p0) {
        return mTarget.commitCompletion(p0);
    }
    public boolean commitContent(android.view.inputmethod.InputContentInfo p0, int p1, android.os.Bundle p2) {
        return mTarget.commitContent(p0, p1, p2);
    }
    public boolean commitCorrection(android.view.inputmethod.CorrectionInfo p0) {
        return mTarget.commitCorrection(p0);
    }
    public boolean commitText(CharSequence p0, int p1) {
        return mTarget.commitText(p0, p1);
    }
    public boolean commitText(CharSequence p0, int p1, android.view.inputmethod.TextAttribute p2) {
        return mTarget.commitText(p0, p1, p2);
    }
    public boolean deleteSurroundingText(int p0, int p1) {
        return mTarget.deleteSurroundingText(p0, p1);
    }
    public boolean deleteSurroundingTextInCodePoints(int p0, int p1) {
        return mTarget.deleteSurroundingTextInCodePoints(p0, p1);
    }
    public boolean endBatchEdit() {
        return mTarget.endBatchEdit();
    }
    public boolean finishComposingText() {
        return mTarget.finishComposingText();
    }
    public int getCursorCapsMode(int p0) {
        return mTarget.getCursorCapsMode(p0);
    }
    public android.view.inputmethod.ExtractedText getExtractedText(android.view.inputmethod.ExtractedTextRequest p0, int p1) {
        return mTarget.getExtractedText(p0, p1);
    }
    public android.os.Handler getHandler() {
        return mTarget.getHandler();
    }
    public CharSequence getSelectedText(int p0) {
        return mTarget.getSelectedText(p0);
    }
    public android.view.inputmethod.SurroundingText getSurroundingText(int p0, int p1, int p2) {
        return mTarget.getSurroundingText(p0, p1, p2);
    }
    public CharSequence getTextAfterCursor(int p0, int p1) {
        return mTarget.getTextAfterCursor(p0, p1);
    }
    public CharSequence getTextBeforeCursor(int p0, int p1) {
        return mTarget.getTextBeforeCursor(p0, p1);
    }
    public boolean performContextMenuAction(int p0) {
        return mTarget.performContextMenuAction(p0);
    }
    public boolean performEditorAction(int p0) {
        return mTarget.performEditorAction(p0);
    }
    public void performHandwritingGesture(android.view.inputmethod.HandwritingGesture p0, java.util.concurrent.Executor p1, java.util.function.IntConsumer p2) {
        mTarget.performHandwritingGesture(p0, p1, p2);
    }
    public boolean performPrivateCommand(String p0, android.os.Bundle p1) {
        return mTarget.performPrivateCommand(p0, p1);
    }
    public boolean performSpellCheck() {
        return mTarget.performSpellCheck();
    }
    public boolean previewHandwritingGesture(android.view.inputmethod.PreviewableHandwritingGesture p0, android.os.CancellationSignal p1) {
        return mTarget.previewHandwritingGesture(p0, p1);
    }
    public boolean replaceText(int p0, int p1, CharSequence p2, int p3, android.view.inputmethod.TextAttribute p4) {
        return mTarget.replaceText(p0, p1, p2, p3, p4);
    }
    public boolean reportFullscreenMode(boolean p0) {
        return mTarget.reportFullscreenMode(p0);
    }
    public boolean requestCursorUpdates(int p0) {
        return mTarget.requestCursorUpdates(p0);
    }
    public boolean requestCursorUpdates(int p0, int p1) {
        return mTarget.requestCursorUpdates(p0, p1);
    }
    public void requestTextBoundsInfo(android.graphics.RectF p0, java.util.concurrent.Executor p1, java.util.function.Consumer<android.view.inputmethod.TextBoundsInfoResult> p2) {
        mTarget.requestTextBoundsInfo(p0, p1, p2);
    }
    public boolean sendKeyEvent(android.view.KeyEvent p0) {
        return mTarget.sendKeyEvent(p0);
    }
    public boolean setComposingRegion(int p0, int p1) {
        return mTarget.setComposingRegion(p0, p1);
    }
    public boolean setComposingRegion(int p0, int p1, android.view.inputmethod.TextAttribute p2) {
        return mTarget.setComposingRegion(p0, p1, p2);
    }
    public boolean setComposingText(CharSequence p0, int p1) {
        return mTarget.setComposingText(p0, p1);
    }
    public boolean setComposingText(CharSequence p0, int p1, android.view.inputmethod.TextAttribute p2) {
        return mTarget.setComposingText(p0, p1, p2);
    }
    public boolean setImeConsumesInput(boolean p0) {
        return mTarget.setImeConsumesInput(p0);
    }
    public boolean setSelection(int p0, int p1) {
        return mTarget.setSelection(p0, p1);
    }
    public void setTarget(android.view.inputmethod.InputConnection p0) {
        if (mTarget != null && !mMutable) {
            throw new SecurityException("not mutable");
        }
        mTarget = p0;
    }
    public android.view.inputmethod.TextSnapshot takeSnapshot() {
        return mTarget.takeSnapshot();
    }
}
