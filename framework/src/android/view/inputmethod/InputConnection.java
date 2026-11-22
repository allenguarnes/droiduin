package android.view.inputmethod;

public interface InputConnection {
    public static final int CURSOR_UPDATE_FILTER_CHARACTER_BOUNDS = 8;
    public static final int CURSOR_UPDATE_FILTER_EDITOR_BOUNDS = 4;
    public static final int CURSOR_UPDATE_FILTER_INSERTION_MARKER = 16;
    public static final int CURSOR_UPDATE_FILTER_TEXT_APPEARANCE = 64;
    public static final int CURSOR_UPDATE_FILTER_VISIBLE_LINE_BOUNDS = 32;
    public static final int CURSOR_UPDATE_IMMEDIATE = 1;
    public static final int CURSOR_UPDATE_MONITOR = 2;
    public static final int GET_EXTRACTED_TEXT_MONITOR = 1;
    public static final int GET_TEXT_WITH_STYLES = 1;
    public static final int HANDWRITING_GESTURE_RESULT_CANCELLED = 4;
    public static final int HANDWRITING_GESTURE_RESULT_FAILED = 3;
    public static final int HANDWRITING_GESTURE_RESULT_FALLBACK = 5;
    public static final int HANDWRITING_GESTURE_RESULT_SUCCESS = 1;
    public static final int HANDWRITING_GESTURE_RESULT_UNKNOWN = 0;
    public static final int HANDWRITING_GESTURE_RESULT_UNSUPPORTED = 2;
    public static final int INPUT_CONTENT_GRANT_READ_URI_PERMISSION = 1;
    public boolean beginBatchEdit();
    public boolean clearMetaKeyStates(int p0);
    public void closeConnection();
    public boolean commitCompletion(android.view.inputmethod.CompletionInfo p0);
    public boolean commitContent(android.view.inputmethod.InputContentInfo p0, int p1, android.os.Bundle p2);
    public boolean commitCorrection(android.view.inputmethod.CorrectionInfo p0);
    public boolean commitText(CharSequence p0, int p1);
    public default boolean commitText(CharSequence p0, int p1, android.view.inputmethod.TextAttribute p2) {
        return commitText(p0, p1);
    }
    public boolean deleteSurroundingText(int p0, int p1);
    public boolean deleteSurroundingTextInCodePoints(int p0, int p1);
    public boolean endBatchEdit();
    public boolean finishComposingText();
    public int getCursorCapsMode(int p0);
    public android.view.inputmethod.ExtractedText getExtractedText(android.view.inputmethod.ExtractedTextRequest p0, int p1);
    public android.os.Handler getHandler();
    public CharSequence getSelectedText(int p0);
    /** AOSP default: before + selection + after, offset unknown (-1). */
    public default android.view.inputmethod.SurroundingText getSurroundingText(int p0, int p1, int p2) {
        CharSequence before = getTextBeforeCursor(p0, p2);
        if (before == null) {
            return null;
        }
        CharSequence after = getTextAfterCursor(p1, p2);
        if (after == null) {
            return null;
        }
        CharSequence selected = getSelectedText(p2);
        if (selected == null) {
            selected = "";
        }
        CharSequence text = new StringBuilder(before).append(selected).append(after);
        return new SurroundingText(text, before.length(), before.length() + selected.length(), -1);
    }
    public CharSequence getTextAfterCursor(int p0, int p1);
    public CharSequence getTextBeforeCursor(int p0, int p1);
    public boolean performContextMenuAction(int p0);
    public boolean performEditorAction(int p0);
    public default void performHandwritingGesture(android.view.inputmethod.HandwritingGesture p0, java.util.concurrent.Executor p1, java.util.function.IntConsumer p2) {
    }
    public boolean performPrivateCommand(String p0, android.os.Bundle p1);
    public default boolean performSpellCheck() {
        return false;
    }
    public default boolean previewHandwritingGesture(android.view.inputmethod.PreviewableHandwritingGesture p0, android.os.CancellationSignal p1) {
        return false;
    }
    public default boolean replaceText(int p0, int p1, CharSequence p2, int p3, android.view.inputmethod.TextAttribute p4) {
        beginBatchEdit();
        finishComposingText();
        setSelection(p0, p1);
        commitText(p2, p3, p4);
        endBatchEdit();
        return true;
    }
    public boolean reportFullscreenMode(boolean p0);
    public boolean requestCursorUpdates(int p0);
    public default boolean requestCursorUpdates(int p0, int p1) {
        return p1 == 0 && requestCursorUpdates(p0);
    }
    public default void requestTextBoundsInfo(android.graphics.RectF p0, java.util.concurrent.Executor p1, java.util.function.Consumer<android.view.inputmethod.TextBoundsInfoResult> p2) {
    }
    public boolean sendKeyEvent(android.view.KeyEvent p0);
    public boolean setComposingRegion(int p0, int p1);
    public default boolean setComposingRegion(int p0, int p1, android.view.inputmethod.TextAttribute p2) {
        return setComposingRegion(p0, p1);
    }
    public boolean setComposingText(CharSequence p0, int p1);
    public default boolean setComposingText(CharSequence p0, int p1, android.view.inputmethod.TextAttribute p2) {
        return setComposingText(p0, p1);
    }
    public default boolean setImeConsumesInput(boolean p0) {
        return false;
    }
    public boolean setSelection(int p0, int p1);
    public default android.view.inputmethod.TextSnapshot takeSnapshot() {
        return null;
    }
}
