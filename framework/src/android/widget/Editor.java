/*
 * Copyright (C) 2012 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

// Derived from AOSP frameworks/base/core/java/android/widget/Editor.java @ android-15.0.0_r36 (cursor drawable: loadCursorDrawable, updateCursorPosition, clampHorizontalPosition, drawCursor)

package android.widget;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import android.text.Editable;
import android.text.Layout;
import android.text.Selection;
import android.text.Spannable;
import android.text.TextUtils;
import android.text.TextPaint;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.ViewConfiguration;

import java.text.BreakIterator;

/**
 * The editing side of an editable or selectable {@link TextView} (AOSP's {@code Editor}, much
 * reduced): the blinking insertion cursor drawable (editable text only), the selection highlight,
 * tap-to-place the cursor, mouse selection (press and drag, Shift+click, double-click selects a
 * word) and the clipboard commands (select all, cut, copy, paste). There are no handles,
 * action modes or floating toolbar, spell checking or input method connections.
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
    /** {@link TextView#setTextIsSelectable}: focusable, selectable text without editing. */
    boolean mTextIsSelectable;
    /** Where the mouse drag that is selecting started; -1 when not dragging. */
    private int mDragAnchor = -1;
    /** Whether the drag left its anchor offset. */
    private boolean mDragMoved;
    /** When the last plain click (no drag, no double-click) ended, for double-clicks; or 0. */
    private long mLastClickTime;
    private float mLastDownX, mLastDownY;

    Editor(TextView textView) {
        mTextView = textView;
    }

    private boolean shouldBlink() {
        // AOSP Editor.isCursorVisible: only editable text shows the cursor.
        if (!(mTextView.getText() instanceof Editable)
                || !mTextView.isCursorVisible() || !mTextView.isFocused()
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

    /**
     * Draws the selection highlight under the text, translated to the layout; the text layout's
     * position is {@code cursorOffsetVertical} below the drawn layout's (a shown hint's).
     */
    void drawHighlight(Canvas canvas, Layout layout, TextPaint paint, int highlightColor,
            int cursorOffsetVertical) {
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
            canvas.drawRect(Math.min(left, right), layout.getLineTop(line) + cursorOffsetVertical,
                    Math.max(left, right), layout.getLineBottom(line) + cursorOffsetVertical,
                    paint);
        }
    }

    // Derived from AOSP Editor: the cursor drawable's loading, position (updateCursorPosition,
    // clampHorizontalPosition) and drawing (drawCursor), under the text.

    /** The theme's or app's {@code textCursorDrawable} (accent-tinted in the Material themes). */
    private Drawable mDrawableForCursor;
    private Rect mTempRect;

    void loadCursorDrawable() {
        if (mDrawableForCursor == null) {
            mDrawableForCursor = mTextView.getTextCursorDrawable();
        }
    }

    /**
     * Draws the insertion cursor drawable while it is in its on half of the blink, before the
     * text (AOSP Editor.onDraw); the canvas is at the drawn layout, {@code cursorOffsetVertical}
     * above the text layout.
     */
    void drawCursor(Canvas canvas, int cursorOffsetVertical) {
        if (!shouldBlink() || !cursorOn()) {
            return;
        }
        updateCursorPosition();
        final boolean translate = cursorOffsetVertical != 0;
        if (translate) canvas.translate(0, cursorOffsetVertical);
        if (mDrawableForCursor != null) {
            mDrawableForCursor.draw(canvas);
        }
        if (translate) canvas.translate(0, -cursorOffsetVertical);
    }

    void updateCursorPosition() {
        loadCursorDrawable();
        if (mDrawableForCursor == null) {
            return;
        }

        final Layout layout = mTextView.getLayout();
        final int offset = mTextView.getSelectionStart();
        final int line = layout.getLineForOffset(offset);
        final int top = layout.getLineTop(line);
        final int bottom = layout.getLineBottom(line, /* includeLineSpacing= */ false);

        updateCursorPosition(top, bottom, layout.getPrimaryHorizontal(offset));
    }

    private void updateCursorPosition(int top, int bottom, float horizontal) {
        loadCursorDrawable();
        final int left = clampHorizontalPosition(mDrawableForCursor, horizontal);
        final int width = mDrawableForCursor.getIntrinsicWidth();
        mDrawableForCursor.setBounds(left, top - mTempRect.top, left + width,
                bottom + mTempRect.bottom);
    }

    /**
     * Return clamped position for the drawable. If the drawable is within the boundaries of the
     * view, then it is offset with the left padding of the cursor drawable. If the drawable is at
     * the beginning or the end of the text then its drawable edge is aligned with left or right of
     * the view boundary. If the drawable is null, horizontal parameter is aligned to left or right
     * of the view.
     *
     * @param drawable Drawable. Can be null.
     * @param horizontal Horizontal position for the drawable.
     * @return The clamped horizontal position for the drawable.
     */
    private int clampHorizontalPosition(final Drawable drawable, float horizontal) {
        horizontal = Math.max(0.5f, horizontal - 0.5f);
        if (mTempRect == null) mTempRect = new Rect();

        int drawableWidth = 0;
        if (drawable != null) {
            drawable.getPadding(mTempRect);
            drawableWidth = drawable.getIntrinsicWidth();
        } else {
            mTempRect.setEmpty();
        }

        int scrollX = mTextView.getScrollX();
        float horizontalDiff = horizontal - scrollX;
        int viewClippedWidth = mTextView.getWidth() - mTextView.getCompoundPaddingLeft()
                - mTextView.getCompoundPaddingRight();

        final int left;
        if (horizontalDiff >= (viewClippedWidth - 1f)) {
            // at the rightmost position
            left = viewClippedWidth + scrollX - (drawableWidth - mTempRect.right);
        } else if (Math.abs(horizontalDiff) <= 1f
                || (TextUtils.isEmpty(mTextView.getText())
                        && (TextView.VERY_WIDE - scrollX) <= (viewClippedWidth + 1f)
                        && horizontal <= 1f)) {
            // at the leftmost position
            left = scrollX - mTempRect.left;
        } else {
            left = (int) horizontal - mTempRect.left;
        }
        return left;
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

    /**
     * Mouse selection, as AOSP's Editor does for {@code SOURCE_MOUSE}: a press focuses the
     * view and places the cursor (Shift extends the selection), dragging selects from there,
     * and a double-click selects the word. Touch input is left to the tap path.
     *
     * @return whether the event was used
     */
    boolean onTouchEvent(MotionEvent event) {
        if (!event.isFromSource(InputDevice.SOURCE_MOUSE)
                || !(mTextView.getText() instanceof Spannable sp) || !mTextView.isEnabled()
                || mTextView.getLayout() == null) {
            return false;
        }
        final int offset = mTextView.getOffsetForPosition(event.getX(), event.getY());
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                if (!mTextView.isFocused() && !mTextView.requestFocus()) {
                    return false;
                }
                final int slop = ViewConfiguration.get(mTextView.getContext())
                        .getScaledDoubleTapSlop();
                final float dx = event.getX() - mLastDownX;
                final float dy = event.getY() - mLastDownY;
                final boolean doubleClick = mLastClickTime != 0
                        && event.getEventTime() - mLastClickTime
                                <= ViewConfiguration.getDoubleTapTimeout()
                        && dx * dx + dy * dy <= (float) slop * slop;
                mDragMoved = false;
                mLastDownX = event.getX();
                mLastDownY = event.getY();
                mDragAnchor = -1;
                if (offset < 0) {
                    return true;
                }
                if (doubleClick) {
                    selectWord(sp, offset);
                } else if ((event.getMetaState() & android.view.KeyEvent.META_SHIFT_ON) != 0
                        && Selection.getSelectionStart(sp) >= 0) {
                    mDragAnchor = Selection.getSelectionStart(sp);
                    Selection.setSelection(sp, mDragAnchor, offset);
                } else {
                    mDragAnchor = offset;
                    Selection.setSelection(sp, offset);
                }
                makeBlink();
                return true;
            }
            case MotionEvent.ACTION_MOVE:
                if (mDragAnchor >= 0 && offset >= 0 && (mDragMoved || offset != mDragAnchor)) {
                    mDragMoved = true;
                    mTextView.cancelLongPress();
                    Selection.setSelection(sp, mDragAnchor, offset);
                }
                return mDragAnchor >= 0;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                // Used either way: the press already placed the cursor or selection.
                mLastClickTime = mDragAnchor >= 0 && !mDragMoved ? event.getEventTime() : 0;
                mDragAnchor = -1;
                return true;
            default:
                return false;
        }
    }

    /** Selects the word at {@code offset}, or the one just before it at a word's end. */
    private static void selectWord(Spannable text, int offset) {
        final int length = text.length();
        if (length == 0) {
            return;
        }
        int at = Math.min(offset, length - 1);
        if (!Character.isLetterOrDigit(text.charAt(at)) && at > 0
                && Character.isLetterOrDigit(text.charAt(at - 1))) {
            at--;
        }
        BreakIterator words = BreakIterator.getWordInstance();
        words.setText(text.toString());
        final int end = words.following(at);
        final int start = words.previous();
        Selection.setSelection(text, start, end == BreakIterator.DONE ? length : end);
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
