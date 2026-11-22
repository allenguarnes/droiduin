package android.widget;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Canvas;
import android.os.SystemClock;
import android.text.Editable;
import android.text.Layout;
import android.text.Selection;
import android.text.Spannable;
import android.text.TextPaint;

/**
 * The editing side of an editable {@link TextView} (AOSP's {@code Editor}, much reduced): the
 * blinking insertion cursor, the selection highlight, tap-to-place the cursor, and the
 * clipboard commands (select all, cut, copy, paste). There are no handles, action modes,
 * spell checking or input method connections.
 */
final class Editor {
    /** Blink half-period, as AOSP's {@code BLINK}: the cursor is on, then off, this long. */
    static final int BLINK = 500;

    private final TextView mTextView;
    /** When the cursor last restarted on (a move or edit shows it at once). */
    private long mShowCursor;
    private final Runnable mBlink = new Runnable() {
        @Override
        public void run() {
            if (!shouldBlink()) {
                return;
            }
            // One redraw per half-period, not a frame loop: only the cursor's state changes.
            mTextView.invalidate();
            mTextView.postDelayed(this, BLINK);
        }
    };
    private boolean mBlinkPosted;

    Editor(TextView textView) {
        mTextView = textView;
    }

    private boolean shouldBlink() {
        if (!mTextView.isCursorVisible() || !mTextView.isFocused()
                || !mTextView.hasWindowFocus() || !mTextView.isEnabled()) {
            return false;
        }
        CharSequence text = mTextView.getText();
        int start = Selection.getSelectionStart(text);
        return start >= 0 && start == Selection.getSelectionEnd(text);
    }

    /** Shows the cursor now and (re)starts blinking if it should blink. */
    void makeBlink() {
        mShowCursor = SystemClock.uptimeMillis();
        mTextView.removeCallbacks(mBlink);
        mBlinkPosted = shouldBlink();
        if (mBlinkPosted) {
            mTextView.postDelayed(mBlink, BLINK);
        }
    }

    /** Stops blinking (focus or window focus lost, detached). */
    void stopBlink() {
        if (mBlinkPosted) {
            mTextView.removeCallbacks(mBlink);
            mBlinkPosted = false;
        }
    }

    private boolean cursorOn() {
        return (SystemClock.uptimeMillis() - mShowCursor) % (2 * BLINK) < BLINK;
    }

    /** Draws the selection highlight under the text, translated to the layout. */
    void drawHighlight(Canvas canvas, Layout layout, TextPaint paint, int highlightColor) {
        CharSequence text = mTextView.getText();
        int start = Selection.getSelectionStart(text);
        int end = Selection.getSelectionEnd(text);
        if (start == end || start < 0 || end < 0 || !mTextView.isFocused()) {
            return;
        }
        if (start > end) {
            int t = start;
            start = end;
            end = t;
        }
        paint.setColor(highlightColor);
        int first = layout.getLineForOffset(start);
        int last = layout.getLineForOffset(end);
        for (int line = first; line <= last; line++) {
            float left = line == first ? layout.getPrimaryHorizontal(start)
                    : layout.getLineLeft(line);
            float right = line == last ? layout.getPrimaryHorizontal(end)
                    : layout.getLineRight(line);
            canvas.drawRect(Math.min(left, right), layout.getLineTop(line),
                    Math.max(left, right), layout.getLineBottom(line), paint);
        }
    }

    /** Draws the insertion cursor while it is in its on half of the blink. */
    void drawCursor(Canvas canvas, Layout layout, TextPaint paint, int color) {
        if (!shouldBlink() || !cursorOn()) {
            return;
        }
        final int offset = Selection.getSelectionEnd(mTextView.getText());
        final int line = layout.getLineForOffset(offset);
        float x = layout.getPrimaryHorizontal(offset);
        final float width =
                Math.max(1f, 2f * mTextView.getResources().getDisplayMetrics().density);
        // AOSP Editor.clampHorizontalPosition: keep the cursor inside the text box.
        x = Math.max(0, Math.min(x, layout.getWidth() - width));
        paint.setColor(color);
        canvas.drawRect(x, layout.getLineTop(line), x + width, layout.getLineBottom(line), paint);
    }

    /** A tap in focused editable text places the cursor there. */
    void onTap(float x, float y) {
        if (mTextView.getText() instanceof Spannable sp) {
            int offset = mTextView.getOffsetForPosition(x, y);
            if (offset >= 0) {
                Selection.setSelection(sp, offset);
            }
        }
    }

    /** AOSP TextView.onTextContextMenuItem for the clipboard and selection commands. */
    boolean onTextContextMenuItem(int id) {
        CharSequence text = mTextView.getText();
        int min = 0;
        int max = text.length();
        if (mTextView.isFocused()) {
            final int selStart = Selection.getSelectionStart(text);
            final int selEnd = Selection.getSelectionEnd(text);
            min = Math.max(0, Math.min(selStart, selEnd));
            max = Math.max(0, Math.max(selStart, selEnd));
        }
        final boolean editable = text instanceof Editable;
        switch (id) {
            case android.R.id.selectAll:
                if (text instanceof Spannable sp) {
                    Selection.selectAll(sp);
                    return true;
                }
                return false;
            case android.R.id.cut:
                if (!editable || min == max) {
                    return false;
                }
                setPrimaryClip(text.subSequence(min, max));
                ((Editable) text).delete(min, max);
                return true;
            case android.R.id.copy:
                if (min == max) {
                    return false;
                }
                setPrimaryClip(text.subSequence(min, max));
                if (text instanceof Spannable sp) {
                    Selection.setSelection(sp, max);
                }
                return true;
            case android.R.id.paste:
            case android.R.id.pasteAsPlainText:
                return editable && paste((Editable) text, min, max);
            default:
                return false;
        }
    }

    private ClipboardManager clipboard() {
        return (ClipboardManager) mTextView.getContext()
                .getSystemService(Context.CLIPBOARD_SERVICE);
    }

    private void setPrimaryClip(CharSequence text) {
        ClipboardManager cm = clipboard();
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText(null, text.toString()));
        }
    }

    private boolean paste(Editable text, int min, int max) {
        ClipboardManager cm = clipboard();
        ClipData clip = cm != null ? cm.getPrimaryClip() : null;
        if (clip == null) {
            return false;
        }
        StringBuilder paste = new StringBuilder();
        for (int i = 0; i < clip.getItemCount(); i++) {
            CharSequence item = clip.getItemAt(i).coerceToText(mTextView.getContext());
            if (item != null) {
                if (paste.length() > 0) {
                    paste.append('\n');
                }
                paste.append(item);
            }
        }
        Selection.setSelection(text, max);
        text.replace(min, max, paste);
        return true;
    }
}
