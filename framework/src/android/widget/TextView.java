package android.widget;

import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.TypedArray;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.text.TextUtils;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.Gravity;

/**
 * Displays text. A lean TextView: text and hint, size, color state lists, gravity,
 * min/max lines, single line, end ellipsizing, line spacing and font padding, with text
 * appearance styles resolved as on Android. Lines are broken greedily at spaces with
 * {@link Paint#breakText}; spans, editing, compound drawables, typefaces, links and
 * selection are not supported (a full {@code StaticLayout} comes later).
 *
 * <p>Text is measured and laid out lazily: a TextView measured EXACTLY in both dimensions
 * never touches its {@link Paint} until it draws.
 */
public class TextView extends android.view.View implements android.view.ViewTreeObserver.OnPreDrawListener {
    public static final int AUTO_SIZE_TEXT_TYPE_NONE = 0;
    public static final int AUTO_SIZE_TEXT_TYPE_UNIFORM = 1;
    public static final int FOCUSED_SEARCH_RESULT_INDEX_NONE = -1;
    private static final int DEFAULT_TEXT_SIZE_PX = 15;
    private static final String ELLIPSIS = "…";

    private static final int[] APPEARANCE_ATTRS = {
        android.R.attr.textSize,
        android.R.attr.textColor,
        android.R.attr.textColorHint,
    };
    private static final int[] TEXT_VIEW_ATTRS = {
        android.R.attr.textAppearance,
        android.R.attr.textSize,
        android.R.attr.textColor,
        android.R.attr.textColorHint,
        android.R.attr.text,
        android.R.attr.hint,
        android.R.attr.gravity,
        android.R.attr.maxLines,
        android.R.attr.minLines,
        android.R.attr.lines,
        android.R.attr.singleLine,
        android.R.attr.ellipsize,
        android.R.attr.lineSpacingExtra,
        android.R.attr.lineSpacingMultiplier,
        android.R.attr.includeFontPadding,
    };
    private static final int A_TEXT_APPEARANCE = 0;
    private static final int A_TEXT_SIZE = 1;
    private static final int A_TEXT_COLOR = 2;
    private static final int A_TEXT_COLOR_HINT = 3;
    private static final int A_TEXT = 4;
    private static final int A_HINT = 5;
    private static final int A_GRAVITY = 6;
    private static final int A_MAX_LINES = 7;
    private static final int A_MIN_LINES = 8;
    private static final int A_LINES = 9;
    private static final int A_SINGLE_LINE = 10;
    private static final int A_ELLIPSIZE = 11;
    private static final int A_LINE_SPACING_EXTRA = 12;
    private static final int A_LINE_SPACING_MULTIPLIER = 13;
    private static final int A_INCLUDE_FONT_PADDING = 14;
    /** {@code android:ellipsize="end"}. */
    private static final int ELLIPSIZE_END = 3;

    private CharSequence mText = "";
    private CharSequence mHint;
    private ColorStateList mTextColor;
    private ColorStateList mHintTextColor;
    private int mCurTextColor;
    private int mCurHintTextColor;
    private float mTextSize = DEFAULT_TEXT_SIZE_PX;
    private int mGravity = Gravity.TOP | Gravity.START;
    private int mMaxLines = Integer.MAX_VALUE;
    private int mMinLines;
    private boolean mSingleLine;
    private TextUtils.TruncateAt mEllipsize;
    private float mSpacingMult = 1.0f;
    private float mSpacingAdd;
    private boolean mIncludePad = true;

    /** Created on first text measurement, so EXACTLY-sized views never need one to lay out. */
    private Paint mPaint;
    private Paint.FontMetrics mFontMetrics;
    private boolean mPaintDirty = true;

    // Line layout: [start, end) per line into the displayed text, for mLayoutWidth.
    private int[] mLineStart = new int[4];
    private int[] mLineEnd = new int[4];
    private int mLineCount;
    private int mLayoutWidth = -1;
    /** The last line with an ellipsis, or null. */
    private String mEllipsizedLine;

    public TextView(android.content.Context context) {
        this(context, null);
    }

    public TextView(android.content.Context context, android.util.AttributeSet attrs) {
        this(context, attrs, android.R.attr.textViewStyle);
    }

    public TextView(android.content.Context context, android.util.AttributeSet attrs, int defStyleAttr) {
        this(context, attrs, defStyleAttr, 0);
    }

    public TextView(android.content.Context context, android.util.AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
        final android.content.res.Resources.Theme theme = context.getTheme();
        TypedArray a = theme.obtainStyledAttributes(attrs, TEXT_VIEW_ATTRS, defStyleAttr,
                defStyleRes);
        // The text appearance first; the view's own attributes override it.
        final int ap = a.getResourceId(A_TEXT_APPEARANCE, 0);
        if (ap != 0) {
            TypedArray appearance = theme.obtainStyledAttributes(ap, APPEARANCE_ATTRS);
            readTextAppearance(appearance, 0, 1, 2);
            appearance.recycle();
        }
        readTextAppearance(a, A_TEXT_SIZE, A_TEXT_COLOR, A_TEXT_COLOR_HINT);

        CharSequence text = "";
        int lines = -1;
        boolean singleLine = false;
        final int n = a.getIndexCount();
        for (int i = 0; i < n; i++) {
            final int attr = a.getIndex(i);
            switch (attr) {
                case A_TEXT:
                    text = a.getText(attr);
                    break;
                case A_HINT:
                    mHint = a.getText(attr);
                    break;
                case A_GRAVITY:
                    mGravity = a.getInt(attr, mGravity);
                    break;
                case A_MAX_LINES:
                    mMaxLines = a.getInt(attr, Integer.MAX_VALUE);
                    break;
                case A_MIN_LINES:
                    mMinLines = a.getInt(attr, 0);
                    break;
                case A_LINES:
                    lines = a.getInt(attr, -1);
                    break;
                case A_SINGLE_LINE:
                    singleLine = a.getBoolean(attr, false);
                    break;
                case A_ELLIPSIZE:
                    if (a.getInt(attr, 0) == ELLIPSIZE_END) {
                        mEllipsize = TextUtils.TruncateAt.END;
                    }
                    break;
                case A_LINE_SPACING_EXTRA:
                    mSpacingAdd = a.getDimensionPixelSize(attr, 0);
                    break;
                case A_LINE_SPACING_MULTIPLIER:
                    mSpacingMult = a.getFloat(attr, 1.0f);
                    break;
                case A_INCLUDE_FONT_PADDING:
                    mIncludePad = a.getBoolean(attr, true);
                    break;
                default:
                    break;
            }
        }
        a.recycle();
        if (lines >= 0) {
            mMinLines = mMaxLines = lines;
        }
        if (singleLine) {
            mSingleLine = true;
            mMaxLines = 1;
        }
        if (mTextColor == null) {
            mTextColor = ColorStateList.valueOf(0xFF000000);
        }
        mText = text != null ? text : "";
        updateTextColors();
    }

    private void readTextAppearance(TypedArray a, int size, int color, int hint) {
        if (a.hasValue(size)) {
            mTextSize = a.getDimensionPixelSize(size, (int) mTextSize);
        }
        if (a.hasValue(color)) {
            mTextColor = a.getColorStateList(color);
        }
        if (a.hasValue(hint)) {
            mHintTextColor = a.getColorStateList(hint);
        }
    }

    // ---------------------------------------------------------------------------------------
    // Text and properties

    public CharSequence getText() {
        return mText;
    }

    public int length() {
        return mText.length();
    }

    public final void setText(CharSequence text) {
        setText(text, BufferType.NORMAL);
    }

    public void setText(CharSequence text, android.widget.TextView.BufferType type) {
        if (text == null) {
            text = "";
        }
        mText = text;
        textChanged();
    }

    public final void setText(char[] text, int start, int len) {
        if (start < 0 || len < 0 || start + len > text.length) {
            throw new IndexOutOfBoundsException(start + ", " + len);
        }
        setText(new String(text, start, len));
    }

    public final void setText(int resid) {
        setText(getContext().getResources().getText(resid));
    }

    public final void setText(int resid, android.widget.TextView.BufferType type) {
        setText(getContext().getResources().getText(resid), type);
    }

    public final void append(CharSequence text) {
        append(text, 0, text.length());
    }

    public void append(CharSequence text, int start, int end) {
        setText(new StringBuilder(mText.length() + end - start).append(mText)
                .append(text, start, end).toString());
    }

    public CharSequence getHint() {
        return mHint;
    }

    public final void setHint(CharSequence hint) {
        mHint = hint;
        if (mText.length() == 0) {
            textChanged();
        }
    }

    public final void setHint(int resid) {
        setHint(getContext().getResources().getText(resid));
    }

    private void textChanged() {
        mLayoutWidth = -1;
        requestLayout();
        invalidate();
    }

    public float getTextSize() {
        return mTextSize;
    }

    public void setTextSize(float size) {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, size);
    }

    public void setTextSize(int unit, float size) {
        float px = TypedValue.applyDimension(unit, size,
                getContext().getResources().getDisplayMetrics());
        if (px != mTextSize) {
            mTextSize = px;
            mPaintDirty = true;
            textChanged();
        }
    }

    public void setTextColor(int color) {
        mTextColor = ColorStateList.valueOf(color);
        updateTextColors();
    }

    public void setTextColor(android.content.res.ColorStateList colors) {
        if (colors == null) {
            throw new NullPointerException();
        }
        mTextColor = colors;
        updateTextColors();
    }

    public final android.content.res.ColorStateList getTextColors() {
        return mTextColor;
    }

    public final int getCurrentTextColor() {
        return mCurTextColor;
    }

    public final void setHintTextColor(int color) {
        mHintTextColor = ColorStateList.valueOf(color);
        updateTextColors();
    }

    public final void setHintTextColor(android.content.res.ColorStateList colors) {
        mHintTextColor = colors;
        updateTextColors();
    }

    public final int getCurrentHintTextColor() {
        return mHintTextColor != null ? mCurHintTextColor : mCurTextColor;
    }

    private void updateTextColors() {
        final int[] drawableState = getDrawableState();
        boolean inval = false;
        int color = mTextColor.getColorForState(drawableState, 0);
        if (color != mCurTextColor) {
            mCurTextColor = color;
            inval = true;
        }
        if (mHintTextColor != null) {
            color = mHintTextColor.getColorForState(drawableState, 0);
            if (color != mCurHintTextColor) {
                mCurHintTextColor = color;
                if (mText.length() == 0) {
                    inval = true;
                }
            }
        }
        if (inval) {
            invalidate();
        }
    }

    @Override
    protected void drawableStateChanged() {
        super.drawableStateChanged();
        if (mTextColor != null && (mTextColor.isStateful()
                || (mHintTextColor != null && mHintTextColor.isStateful()))) {
            updateTextColors();
        }
    }

    public int getGravity() {
        return mGravity;
    }

    public void setGravity(int gravity) {
        if ((gravity & Gravity.RELATIVE_HORIZONTAL_GRAVITY_MASK) == 0) {
            gravity |= Gravity.START;
        }
        if ((gravity & Gravity.VERTICAL_GRAVITY_MASK) == 0) {
            gravity |= Gravity.TOP;
        }
        if (gravity != mGravity) {
            mGravity = gravity;
            invalidate();
        }
    }

    public int getMaxLines() {
        return mMaxLines;
    }

    public void setMaxLines(int maxLines) {
        mMaxLines = maxLines;
        textChanged();
    }

    public int getMinLines() {
        return mMinLines;
    }

    public void setMinLines(int minLines) {
        mMinLines = minLines;
        textChanged();
    }

    public void setLines(int lines) {
        mMinLines = mMaxLines = lines;
        textChanged();
    }

    public void setSingleLine() {
        setSingleLine(true);
    }

    public void setSingleLine(boolean singleLine) {
        mSingleLine = singleLine;
        mMaxLines = singleLine ? 1 : Integer.MAX_VALUE;
        textChanged();
    }

    public android.text.TextUtils.TruncateAt getEllipsize() {
        return mEllipsize;
    }

    /** Only {@code END} truncates; other modes are kept but lay out as no ellipsizing. */
    public void setEllipsize(android.text.TextUtils.TruncateAt where) {
        if (mEllipsize != where) {
            mEllipsize = where;
            textChanged();
        }
    }

    public void setLineSpacing(float add, float mult) {
        if (mSpacingAdd != add || mSpacingMult != mult) {
            mSpacingAdd = add;
            mSpacingMult = mult;
            textChanged();
        }
    }

    public float getLineSpacingExtra() {
        return mSpacingAdd;
    }

    public float getLineSpacingMultiplier() {
        return mSpacingMult;
    }

    public void setIncludeFontPadding(boolean includepad) {
        if (mIncludePad != includepad) {
            mIncludePad = includepad;
            textChanged();
        }
    }

    public boolean getIncludeFontPadding() {
        return mIncludePad;
    }

    @Override
    public CharSequence getAccessibilityClassName() {
        return TextView.class.getName();
    }

    @Override
    public boolean onPreDraw() {
        return true;
    }

    // ---------------------------------------------------------------------------------------
    // Text measurement and line layout

    private CharSequence displayText() {
        return mText.length() == 0 && mHint != null ? mHint : mText;
    }

    private Paint paint() {
        if (mPaint == null) {
            mPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            mFontMetrics = new Paint.FontMetrics();
        }
        if (mPaintDirty) {
            mPaint.setTextSize(mTextSize);
            mPaint.getFontMetrics(mFontMetrics);
            mPaintDirty = false;
        }
        return mPaint;
    }

    /** Height of one line without spacing (descent - ascent). */
    private int baseLineHeight() {
        paint();
        return Math.round(mFontMetrics.descent - mFontMetrics.ascent);
    }

    public int getLineHeight() {
        return Math.round(baseLineHeight() * mSpacingMult + mSpacingAdd);
    }

    public int getLineCount() {
        if (mLayoutWidth < 0) {
            int width = getWidth() - getPaddingLeft() - getPaddingRight();
            layoutLines(Math.max(0, width));
        }
        return mLineCount;
    }

    /** The widest paragraph of {@code text}, unwrapped. */
    private float desiredWidth(CharSequence text) {
        final int len = text.length();
        if (len == 0) {
            return 0;
        }
        final Paint paint = paint();
        float max = 0;
        int start = 0;
        while (start <= len) {
            int end = mSingleLine ? len : indexOf(text, '\n', start, len);
            if (end > start) {
                max = Math.max(max, paint.measureText(text, start, end));
            }
            start = end + 1;
        }
        return max;
    }

    private static int indexOf(CharSequence text, char c, int start, int end) {
        for (int i = start; i < end; i++) {
            if (text.charAt(i) == c) {
                return i;
            }
        }
        return end;
    }

    private void addLine(int start, int end) {
        if (mLineCount == mLineStart.length) {
            mLineStart = java.util.Arrays.copyOf(mLineStart, mLineCount * 2);
            mLineEnd = java.util.Arrays.copyOf(mLineEnd, mLineCount * 2);
        }
        mLineStart[mLineCount] = start;
        mLineEnd[mLineCount] = end;
        mLineCount++;
    }

    /** Breaks the displayed text into lines at most {@code width} px wide (greedy, at spaces). */
    private void layoutLines(int width) {
        mLineCount = 0;
        mEllipsizedLine = null;
        mLayoutWidth = width;
        final CharSequence text = displayText();
        final int len = text.length();
        if (len == 0) {
            return;
        }
        final Paint paint = paint();
        final float avail = Math.max(1, width);
        int start = 0;
        while (start <= len && mLineCount < mMaxLines) {
            final int paraEnd = mSingleLine ? len : indexOf(text, '\n', start, len);
            if (paraEnd == start) {
                addLine(start, start);
            }
            int pos = start;
            while (pos < paraEnd && mLineCount < mMaxLines) {
                int end = mSingleLine ? paraEnd
                        : pos + Math.max(1, paint.breakText(text, pos, paraEnd, true, avail, null));
                if (end < paraEnd) {
                    // Back off to the last space so words stay whole.
                    int space = end;
                    while (space > pos && text.charAt(space - 1) != ' ') {
                        space--;
                    }
                    if (space > pos) {
                        end = space;
                    }
                }
                addLine(pos, end);
                pos = end;
            }
            start = paraEnd + 1;
        }
        final int last = mLineCount - 1;
        final boolean truncated = mLineEnd[last] < len || mSingleLine
                && paint.measureText(text, mLineStart[last], mLineEnd[last]) > avail;
        if (truncated && mEllipsize == TextUtils.TruncateAt.END) {
            final int s = mLineStart[last];
            final int restEnd = mSingleLine ? len : indexOf(text, '\n', s, len);
            final float room = avail - paint.measureText(ELLIPSIS);
            int fit = room > 0 ? paint.breakText(text, s, restEnd, true, room, null) : 0;
            int e = s + fit;
            while (e > s && text.charAt(e - 1) == ' ') {
                e--;
            }
            mEllipsizedLine = text.subSequence(s, e) + ELLIPSIS;
        }
    }

    /** Height of {@code lines} lines of text, with spacing and font padding. */
    private int textHeight(int lines) {
        if (lines <= 0) {
            return 0;
        }
        final int lineHeight = baseLineHeight();
        final int extra = Math.round(lineHeight * (mSpacingMult - 1) + mSpacingAdd);
        int h = lines * lineHeight + (lines - 1) * extra;
        if (mIncludePad) {
            h += topPad() + bottomPad();
        }
        return h;
    }

    private int topPad() {
        return Math.round(mFontMetrics.ascent - mFontMetrics.top);
    }

    private int bottomPad() {
        return Math.round(mFontMetrics.bottom - mFontMetrics.descent);
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        final int widthMode = MeasureSpec.getMode(widthMeasureSpec);
        final int heightMode = MeasureSpec.getMode(heightMeasureSpec);
        final int widthSize = MeasureSpec.getSize(widthMeasureSpec);
        final int heightSize = MeasureSpec.getSize(heightMeasureSpec);
        final int hPad = getPaddingLeft() + getPaddingRight();
        final int vPad = getPaddingTop() + getPaddingBottom();

        int width;
        if (widthMode == MeasureSpec.EXACTLY) {
            width = widthSize;
        } else {
            float desired = desiredWidth(mText);
            if (mHint != null) {
                desired = Math.max(desired, desiredWidth(mHint));
            }
            width = (int) Math.ceil(desired) + hPad;
            width = Math.max(width, getSuggestedMinimumWidth());
            if (widthMode == MeasureSpec.AT_MOST) {
                width = Math.min(widthSize, width);
            }
        }

        int height;
        if (heightMode == MeasureSpec.EXACTLY) {
            height = heightSize;
            mLayoutWidth = -1; // Laid out when drawn or queried.
        } else {
            layoutLines(width - hPad);
            int lines = Math.max(Math.max(mLineCount, 1), Math.min(mMinLines, mMaxLines));
            height = textHeight(lines) + vPad;
            height = Math.max(height, getSuggestedMinimumHeight());
            if (heightMode == MeasureSpec.AT_MOST) {
                height = Math.min(heightSize, height);
            }
        }
        setMeasuredDimension(width, height);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        if (w - getPaddingLeft() - getPaddingRight() != mLayoutWidth) {
            mLayoutWidth = -1;
        }
    }

    /** Offset of the text block from the top of the content box, per vertical gravity. */
    private int verticalOffset() {
        final int box = getHeight() - getPaddingTop() - getPaddingBottom();
        final int textHeight = textHeight(Math.max(mLineCount, 1));
        switch (mGravity & Gravity.VERTICAL_GRAVITY_MASK) {
            case Gravity.CENTER_VERTICAL:
                return (box - textHeight) / 2;
            case Gravity.BOTTOM:
                return box - textHeight;
            default:
                return 0;
        }
    }

    private void ensureLayout() {
        final int width = Math.max(0, getWidth() - getPaddingLeft() - getPaddingRight());
        if (mLayoutWidth != width) {
            layoutLines(width);
        }
    }

    @Override
    public int getBaseline() {
        ensureLayout();
        final int top = mIncludePad ? topPad() : 0;
        return getPaddingTop() + verticalOffset() + top - Math.round(mFontMetrics.ascent);
    }

    @Override
    protected void onDraw(android.graphics.Canvas canvas) {
        final CharSequence text = displayText();
        if (text.length() == 0) {
            return;
        }
        ensureLayout();
        final Paint paint = paint();
        paint.setColor(mText.length() == 0 ? getCurrentHintTextColor() : mCurTextColor);
        final int left = getPaddingLeft();
        final int top = getPaddingTop();
        final int contentWidth = getWidth() - left - getPaddingRight();
        final int saveCount = canvas.save();
        canvas.clipRect(getScrollX() + left, getScrollY() + top,
                getScrollX() + getWidth() - getPaddingRight(),
                getScrollY() + getHeight() - getPaddingBottom());
        final int lineHeight = baseLineHeight();
        final int step = lineHeight + Math.round(lineHeight * (mSpacingMult - 1) + mSpacingAdd);
        float baseline = top + verticalOffset() + (mIncludePad ? topPad() : 0)
                - mFontMetrics.ascent;
        final int hGravity = Gravity.getAbsoluteGravity(mGravity, getLayoutDirection())
                & Gravity.HORIZONTAL_GRAVITY_MASK;
        for (int i = 0; i < mLineCount; i++) {
            final boolean ellipsized = i == mLineCount - 1 && mEllipsizedLine != null;
            final CharSequence lineText = ellipsized ? mEllipsizedLine : text;
            final int s = ellipsized ? 0 : mLineStart[i];
            int e = ellipsized ? mEllipsizedLine.length() : mLineEnd[i];
            while (e > s && lineText.charAt(e - 1) == ' ') {
                e--; // Trailing spaces take no room when aligning.
            }
            float x = left;
            if (hGravity == Gravity.RIGHT) {
                x += contentWidth - paint.measureText(lineText, s, e);
            } else if (hGravity == Gravity.CENTER_HORIZONTAL) {
                x += (contentWidth - paint.measureText(lineText, s, e)) / 2;
            }
            canvas.drawText(lineText, s, e, x, baseline, paint);
            baseline += step;
        }
        canvas.restoreToCount(saveCount);
    }

    public enum BufferType {
        NORMAL, SPANNABLE, EDITABLE;
    }
    public void addTextChangedListener(android.text.TextWatcher p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#addTextChangedListener(android.text.TextWatcher)");
    }
    public void beginBatchEdit() {
        throw new droiduin.NotImplemented("android.widget.TextView#beginBatchEdit()");
    }
    public boolean bringPointIntoView(int p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#bringPointIntoView(int)");
    }
    public boolean bringPointIntoView(int p0, boolean p1) {
        throw new droiduin.NotImplemented("android.widget.TextView#bringPointIntoView(int,boolean)");
    }
    public void clearComposingText() {
        throw new droiduin.NotImplemented("android.widget.TextView#clearComposingText()");
    }
    public void debug(int p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#debug(int)");
    }
    public boolean didTouchFocusSelect() {
        throw new droiduin.NotImplemented("android.widget.TextView#didTouchFocusSelect()");
    }
    public void endBatchEdit() {
        throw new droiduin.NotImplemented("android.widget.TextView#endBatchEdit()");
    }
    public boolean extractText(android.view.inputmethod.ExtractedTextRequest p0, android.view.inputmethod.ExtractedText p1) {
        throw new droiduin.NotImplemented("android.widget.TextView#extractText(android.view.inputmethod.ExtractedTextRequest,android.view.inputmethod.ExtractedText)");
    }
    public final int getAutoLinkMask() {
        throw new droiduin.NotImplemented("android.widget.TextView#getAutoLinkMask()");
    }
    public int getAutoSizeMaxTextSize() {
        throw new droiduin.NotImplemented("android.widget.TextView#getAutoSizeMaxTextSize()");
    }
    public int getAutoSizeMinTextSize() {
        throw new droiduin.NotImplemented("android.widget.TextView#getAutoSizeMinTextSize()");
    }
    public int getAutoSizeStepGranularity() {
        throw new droiduin.NotImplemented("android.widget.TextView#getAutoSizeStepGranularity()");
    }
    public int[] getAutoSizeTextAvailableSizes() {
        throw new droiduin.NotImplemented("android.widget.TextView#getAutoSizeTextAvailableSizes()");
    }
    public int getAutoSizeTextType() {
        throw new droiduin.NotImplemented("android.widget.TextView#getAutoSizeTextType()");
    }
    public int getBreakStrategy() {
        throw new droiduin.NotImplemented("android.widget.TextView#getBreakStrategy()");
    }
    public int getCompoundDrawablePadding() {
        throw new droiduin.NotImplemented("android.widget.TextView#getCompoundDrawablePadding()");
    }
    public android.graphics.BlendMode getCompoundDrawableTintBlendMode() {
        throw new droiduin.NotImplemented("android.widget.TextView#getCompoundDrawableTintBlendMode()");
    }
    public android.content.res.ColorStateList getCompoundDrawableTintList() {
        throw new droiduin.NotImplemented("android.widget.TextView#getCompoundDrawableTintList()");
    }
    public android.graphics.PorterDuff.Mode getCompoundDrawableTintMode() {
        throw new droiduin.NotImplemented("android.widget.TextView#getCompoundDrawableTintMode()");
    }
    public android.graphics.drawable.Drawable[] getCompoundDrawables() {
        throw new droiduin.NotImplemented("android.widget.TextView#getCompoundDrawables()");
    }
    public android.graphics.drawable.Drawable[] getCompoundDrawablesRelative() {
        throw new droiduin.NotImplemented("android.widget.TextView#getCompoundDrawablesRelative()");
    }
    public int getCompoundPaddingBottom() {
        throw new droiduin.NotImplemented("android.widget.TextView#getCompoundPaddingBottom()");
    }
    public int getCompoundPaddingEnd() {
        throw new droiduin.NotImplemented("android.widget.TextView#getCompoundPaddingEnd()");
    }
    public int getCompoundPaddingLeft() {
        throw new droiduin.NotImplemented("android.widget.TextView#getCompoundPaddingLeft()");
    }
    public int getCompoundPaddingRight() {
        throw new droiduin.NotImplemented("android.widget.TextView#getCompoundPaddingRight()");
    }
    public int getCompoundPaddingStart() {
        throw new droiduin.NotImplemented("android.widget.TextView#getCompoundPaddingStart()");
    }
    public int getCompoundPaddingTop() {
        throw new droiduin.NotImplemented("android.widget.TextView#getCompoundPaddingTop()");
    }
    public android.view.ActionMode.Callback getCustomInsertionActionModeCallback() {
        throw new droiduin.NotImplemented("android.widget.TextView#getCustomInsertionActionModeCallback()");
    }
    public android.view.ActionMode.Callback getCustomSelectionActionModeCallback() {
        throw new droiduin.NotImplemented("android.widget.TextView#getCustomSelectionActionModeCallback()");
    }
    protected boolean getDefaultEditable() {
        throw new droiduin.NotImplemented("android.widget.TextView#getDefaultEditable()");
    }
    protected android.text.method.MovementMethod getDefaultMovementMethod() {
        throw new droiduin.NotImplemented("android.widget.TextView#getDefaultMovementMethod()");
    }
    public android.text.Editable getEditableText() {
        throw new droiduin.NotImplemented("android.widget.TextView#getEditableText()");
    }
    public CharSequence getError() {
        throw new droiduin.NotImplemented("android.widget.TextView#getError()");
    }
    public int getExtendedPaddingBottom() {
        throw new droiduin.NotImplemented("android.widget.TextView#getExtendedPaddingBottom()");
    }
    public int getExtendedPaddingTop() {
        throw new droiduin.NotImplemented("android.widget.TextView#getExtendedPaddingTop()");
    }
    public android.text.InputFilter[] getFilters() {
        throw new droiduin.NotImplemented("android.widget.TextView#getFilters()");
    }
    public int getFirstBaselineToTopHeight() {
        throw new droiduin.NotImplemented("android.widget.TextView#getFirstBaselineToTopHeight()");
    }
    public int getFocusedSearchResultHighlightColor() {
        throw new droiduin.NotImplemented("android.widget.TextView#getFocusedSearchResultHighlightColor()");
    }
    public int getFocusedSearchResultIndex() {
        throw new droiduin.NotImplemented("android.widget.TextView#getFocusedSearchResultIndex()");
    }
    public String getFontFeatureSettings() {
        throw new droiduin.NotImplemented("android.widget.TextView#getFontFeatureSettings()");
    }
    public String getFontVariationSettings() {
        throw new droiduin.NotImplemented("android.widget.TextView#getFontVariationSettings()");
    }
    public boolean getFreezesText() {
        throw new droiduin.NotImplemented("android.widget.TextView#getFreezesText()");
    }
    public int getHighlightColor() {
        throw new droiduin.NotImplemented("android.widget.TextView#getHighlightColor()");
    }
    public android.text.Highlights getHighlights() {
        throw new droiduin.NotImplemented("android.widget.TextView#getHighlights()");
    }
    public final android.content.res.ColorStateList getHintTextColors() {
        throw new droiduin.NotImplemented("android.widget.TextView#getHintTextColors()");
    }
    public int getHyphenationFrequency() {
        throw new droiduin.NotImplemented("android.widget.TextView#getHyphenationFrequency()");
    }
    public int getImeActionId() {
        throw new droiduin.NotImplemented("android.widget.TextView#getImeActionId()");
    }
    public CharSequence getImeActionLabel() {
        throw new droiduin.NotImplemented("android.widget.TextView#getImeActionLabel()");
    }
    public android.os.LocaleList getImeHintLocales() {
        throw new droiduin.NotImplemented("android.widget.TextView#getImeHintLocales()");
    }
    public int getImeOptions() {
        throw new droiduin.NotImplemented("android.widget.TextView#getImeOptions()");
    }
    public android.os.Bundle getInputExtras(boolean p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#getInputExtras(boolean)");
    }
    public int getInputType() {
        throw new droiduin.NotImplemented("android.widget.TextView#getInputType()");
    }
    public int getJustificationMode() {
        throw new droiduin.NotImplemented("android.widget.TextView#getJustificationMode()");
    }
    public final android.text.method.KeyListener getKeyListener() {
        throw new droiduin.NotImplemented("android.widget.TextView#getKeyListener()");
    }
    public int getLastBaselineToBottomHeight() {
        throw new droiduin.NotImplemented("android.widget.TextView#getLastBaselineToBottomHeight()");
    }
    public final android.text.Layout getLayout() {
        throw new droiduin.NotImplemented("android.widget.TextView#getLayout()");
    }
    public float getLetterSpacing() {
        throw new droiduin.NotImplemented("android.widget.TextView#getLetterSpacing()");
    }
    public int getLineBounds(int p0, android.graphics.Rect p1) {
        throw new droiduin.NotImplemented("android.widget.TextView#getLineBounds(int,android.graphics.Rect)");
    }
    public int getLineBreakStyle() {
        throw new droiduin.NotImplemented("android.widget.TextView#getLineBreakStyle()");
    }
    public int getLineBreakWordStyle() {
        throw new droiduin.NotImplemented("android.widget.TextView#getLineBreakWordStyle()");
    }
    public final android.content.res.ColorStateList getLinkTextColors() {
        throw new droiduin.NotImplemented("android.widget.TextView#getLinkTextColors()");
    }
    public final boolean getLinksClickable() {
        throw new droiduin.NotImplemented("android.widget.TextView#getLinksClickable()");
    }
    public int getMarqueeRepeatLimit() {
        throw new droiduin.NotImplemented("android.widget.TextView#getMarqueeRepeatLimit()");
    }
    public int getMaxEms() {
        throw new droiduin.NotImplemented("android.widget.TextView#getMaxEms()");
    }
    public int getMaxHeight() {
        throw new droiduin.NotImplemented("android.widget.TextView#getMaxHeight()");
    }
    public int getMaxWidth() {
        throw new droiduin.NotImplemented("android.widget.TextView#getMaxWidth()");
    }
    public int getMinEms() {
        throw new droiduin.NotImplemented("android.widget.TextView#getMinEms()");
    }
    public int getMinHeight() {
        throw new droiduin.NotImplemented("android.widget.TextView#getMinHeight()");
    }
    public int getMinWidth() {
        throw new droiduin.NotImplemented("android.widget.TextView#getMinWidth()");
    }
    public android.graphics.Paint.FontMetrics getMinimumFontMetrics() {
        throw new droiduin.NotImplemented("android.widget.TextView#getMinimumFontMetrics()");
    }
    public final android.text.method.MovementMethod getMovementMethod() {
        throw new droiduin.NotImplemented("android.widget.TextView#getMovementMethod()");
    }
    public int getOffsetForPosition(float p0, float p1) {
        throw new droiduin.NotImplemented("android.widget.TextView#getOffsetForPosition(float,float)");
    }
    public android.text.TextPaint getPaint() {
        throw new droiduin.NotImplemented("android.widget.TextView#getPaint()");
    }
    public int getPaintFlags() {
        throw new droiduin.NotImplemented("android.widget.TextView#getPaintFlags()");
    }
    public String getPrivateImeOptions() {
        throw new droiduin.NotImplemented("android.widget.TextView#getPrivateImeOptions()");
    }
    public int getSearchResultHighlightColor() {
        throw new droiduin.NotImplemented("android.widget.TextView#getSearchResultHighlightColor()");
    }
    public int[] getSearchResultHighlights() {
        throw new droiduin.NotImplemented("android.widget.TextView#getSearchResultHighlights()");
    }
    public int getSelectionEnd() {
        throw new droiduin.NotImplemented("android.widget.TextView#getSelectionEnd()");
    }
    public int getSelectionStart() {
        throw new droiduin.NotImplemented("android.widget.TextView#getSelectionStart()");
    }
    public int getShadowColor() {
        throw new droiduin.NotImplemented("android.widget.TextView#getShadowColor()");
    }
    public float getShadowDx() {
        throw new droiduin.NotImplemented("android.widget.TextView#getShadowDx()");
    }
    public float getShadowDy() {
        throw new droiduin.NotImplemented("android.widget.TextView#getShadowDy()");
    }
    public float getShadowRadius() {
        throw new droiduin.NotImplemented("android.widget.TextView#getShadowRadius()");
    }
    public boolean getShiftDrawingOffsetForStartOverhang() {
        throw new droiduin.NotImplemented("android.widget.TextView#getShiftDrawingOffsetForStartOverhang()");
    }
    public final boolean getShowSoftInputOnFocus() {
        throw new droiduin.NotImplemented("android.widget.TextView#getShowSoftInputOnFocus()");
    }
    public android.view.textclassifier.TextClassifier getTextClassifier() {
        throw new droiduin.NotImplemented("android.widget.TextView#getTextClassifier()");
    }
    public android.graphics.drawable.Drawable getTextCursorDrawable() {
        throw new droiduin.NotImplemented("android.widget.TextView#getTextCursorDrawable()");
    }
    public android.text.TextDirectionHeuristic getTextDirectionHeuristic() {
        throw new droiduin.NotImplemented("android.widget.TextView#getTextDirectionHeuristic()");
    }
    public java.util.Locale getTextLocale() {
        throw new droiduin.NotImplemented("android.widget.TextView#getTextLocale()");
    }
    public android.os.LocaleList getTextLocales() {
        throw new droiduin.NotImplemented("android.widget.TextView#getTextLocales()");
    }
    public android.text.PrecomputedText.Params getTextMetricsParams() {
        throw new droiduin.NotImplemented("android.widget.TextView#getTextMetricsParams()");
    }
    public float getTextScaleX() {
        throw new droiduin.NotImplemented("android.widget.TextView#getTextScaleX()");
    }
    public android.graphics.drawable.Drawable getTextSelectHandle() {
        throw new droiduin.NotImplemented("android.widget.TextView#getTextSelectHandle()");
    }
    public android.graphics.drawable.Drawable getTextSelectHandleLeft() {
        throw new droiduin.NotImplemented("android.widget.TextView#getTextSelectHandleLeft()");
    }
    public android.graphics.drawable.Drawable getTextSelectHandleRight() {
        throw new droiduin.NotImplemented("android.widget.TextView#getTextSelectHandleRight()");
    }
    public int getTextSizeUnit() {
        throw new droiduin.NotImplemented("android.widget.TextView#getTextSizeUnit()");
    }
    public int getTotalPaddingBottom() {
        throw new droiduin.NotImplemented("android.widget.TextView#getTotalPaddingBottom()");
    }
    public int getTotalPaddingEnd() {
        throw new droiduin.NotImplemented("android.widget.TextView#getTotalPaddingEnd()");
    }
    public int getTotalPaddingLeft() {
        throw new droiduin.NotImplemented("android.widget.TextView#getTotalPaddingLeft()");
    }
    public int getTotalPaddingRight() {
        throw new droiduin.NotImplemented("android.widget.TextView#getTotalPaddingRight()");
    }
    public int getTotalPaddingStart() {
        throw new droiduin.NotImplemented("android.widget.TextView#getTotalPaddingStart()");
    }
    public int getTotalPaddingTop() {
        throw new droiduin.NotImplemented("android.widget.TextView#getTotalPaddingTop()");
    }
    public final android.text.method.TransformationMethod getTransformationMethod() {
        throw new droiduin.NotImplemented("android.widget.TextView#getTransformationMethod()");
    }
    public android.graphics.Typeface getTypeface() {
        throw new droiduin.NotImplemented("android.widget.TextView#getTypeface()");
    }
    public android.text.style.URLSpan[] getUrls() {
        throw new droiduin.NotImplemented("android.widget.TextView#getUrls()");
    }
    public boolean getUseBoundsForWidth() {
        throw new droiduin.NotImplemented("android.widget.TextView#getUseBoundsForWidth()");
    }
    public boolean hasSelection() {
        throw new droiduin.NotImplemented("android.widget.TextView#hasSelection()");
    }
    public boolean isAllCaps() {
        throw new droiduin.NotImplemented("android.widget.TextView#isAllCaps()");
    }
    public boolean isCursorVisible() {
        throw new droiduin.NotImplemented("android.widget.TextView#isCursorVisible()");
    }
    public boolean isElegantTextHeight() {
        throw new droiduin.NotImplemented("android.widget.TextView#isElegantTextHeight()");
    }
    public boolean isFallbackLineSpacing() {
        throw new droiduin.NotImplemented("android.widget.TextView#isFallbackLineSpacing()");
    }
    public final boolean isHorizontallyScrollable() {
        throw new droiduin.NotImplemented("android.widget.TextView#isHorizontallyScrollable()");
    }
    public boolean isInputMethodTarget() {
        throw new droiduin.NotImplemented("android.widget.TextView#isInputMethodTarget()");
    }
    public boolean isLocalePreferredLineHeightForMinimumUsed() {
        throw new droiduin.NotImplemented("android.widget.TextView#isLocalePreferredLineHeightForMinimumUsed()");
    }
    public boolean isSingleLine() {
        throw new droiduin.NotImplemented("android.widget.TextView#isSingleLine()");
    }
    public boolean isSuggestionsEnabled() {
        throw new droiduin.NotImplemented("android.widget.TextView#isSuggestionsEnabled()");
    }
    public boolean isTextSelectable() {
        throw new droiduin.NotImplemented("android.widget.TextView#isTextSelectable()");
    }
    public boolean moveCursorToVisibleOffset() {
        throw new droiduin.NotImplemented("android.widget.TextView#moveCursorToVisibleOffset()");
    }
    public void onBeginBatchEdit() {
        throw new droiduin.NotImplemented("android.widget.TextView#onBeginBatchEdit()");
    }
    public void onCommitCompletion(android.view.inputmethod.CompletionInfo p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#onCommitCompletion(android.view.inputmethod.CompletionInfo)");
    }
    public void onCommitCorrection(android.view.inputmethod.CorrectionInfo p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#onCommitCorrection(android.view.inputmethod.CorrectionInfo)");
    }
    public void onEditorAction(int p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#onEditorAction(int)");
    }
    public void onEndBatchEdit() {
        throw new droiduin.NotImplemented("android.widget.TextView#onEndBatchEdit()");
    }
    public boolean onPrivateIMECommand(String p0, android.os.Bundle p1) {
        throw new droiduin.NotImplemented("android.widget.TextView#onPrivateIMECommand(java.lang.String,android.os.Bundle)");
    }
    public void onRestoreInstanceState(android.os.Parcelable p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#onRestoreInstanceState(android.os.Parcelable)");
    }
    public android.os.Parcelable onSaveInstanceState() {
        throw new droiduin.NotImplemented("android.widget.TextView#onSaveInstanceState()");
    }
    protected void onSelectionChanged(int p0, int p1) {
        throw new droiduin.NotImplemented("android.widget.TextView#onSelectionChanged(int,int)");
    }
    protected void onTextChanged(CharSequence p0, int p1, int p2, int p3) {
        throw new droiduin.NotImplemented("android.widget.TextView#onTextChanged(java.lang.CharSequence,int,int,int)");
    }
    public boolean onTextContextMenuItem(int p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#onTextContextMenuItem(int)");
    }
    public void removeTextChangedListener(android.text.TextWatcher p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#removeTextChangedListener(android.text.TextWatcher)");
    }
    public void setAllCaps(boolean p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#setAllCaps(boolean)");
    }
    public final void setAutoLinkMask(int p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#setAutoLinkMask(int)");
    }
    public void setAutoSizeTextTypeUniformWithConfiguration(int p0, int p1, int p2, int p3) {
        throw new droiduin.NotImplemented("android.widget.TextView#setAutoSizeTextTypeUniformWithConfiguration(int,int,int,int)");
    }
    public void setAutoSizeTextTypeUniformWithPresetSizes(int[] p0, int p1) {
        throw new droiduin.NotImplemented("android.widget.TextView#setAutoSizeTextTypeUniformWithPresetSizes(int[],int)");
    }
    public void setAutoSizeTextTypeWithDefaults(int p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#setAutoSizeTextTypeWithDefaults(int)");
    }
    public void setBreakStrategy(int p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#setBreakStrategy(int)");
    }
    public void setCompoundDrawablePadding(int p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#setCompoundDrawablePadding(int)");
    }
    public void setCompoundDrawableTintBlendMode(android.graphics.BlendMode p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#setCompoundDrawableTintBlendMode(android.graphics.BlendMode)");
    }
    public void setCompoundDrawableTintList(android.content.res.ColorStateList p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#setCompoundDrawableTintList(android.content.res.ColorStateList)");
    }
    public void setCompoundDrawableTintMode(android.graphics.PorterDuff.Mode p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#setCompoundDrawableTintMode(android.graphics.PorterDuff.Mode)");
    }
    public void setCompoundDrawables(android.graphics.drawable.Drawable p0, android.graphics.drawable.Drawable p1, android.graphics.drawable.Drawable p2, android.graphics.drawable.Drawable p3) {
        throw new droiduin.NotImplemented("android.widget.TextView#setCompoundDrawables(android.graphics.drawable.Drawable,android.graphics.drawable.Drawable,android.graphics.drawable.Drawable,android.graphics.drawable.Drawable)");
    }
    public void setCompoundDrawablesRelative(android.graphics.drawable.Drawable p0, android.graphics.drawable.Drawable p1, android.graphics.drawable.Drawable p2, android.graphics.drawable.Drawable p3) {
        throw new droiduin.NotImplemented("android.widget.TextView#setCompoundDrawablesRelative(android.graphics.drawable.Drawable,android.graphics.drawable.Drawable,android.graphics.drawable.Drawable,android.graphics.drawable.Drawable)");
    }
    public void setCompoundDrawablesRelativeWithIntrinsicBounds(int p0, int p1, int p2, int p3) {
        throw new droiduin.NotImplemented("android.widget.TextView#setCompoundDrawablesRelativeWithIntrinsicBounds(int,int,int,int)");
    }
    public void setCompoundDrawablesRelativeWithIntrinsicBounds(android.graphics.drawable.Drawable p0, android.graphics.drawable.Drawable p1, android.graphics.drawable.Drawable p2, android.graphics.drawable.Drawable p3) {
        throw new droiduin.NotImplemented("android.widget.TextView#setCompoundDrawablesRelativeWithIntrinsicBounds(android.graphics.drawable.Drawable,android.graphics.drawable.Drawable,android.graphics.drawable.Drawable,android.graphics.drawable.Drawable)");
    }
    public void setCompoundDrawablesWithIntrinsicBounds(int p0, int p1, int p2, int p3) {
        throw new droiduin.NotImplemented("android.widget.TextView#setCompoundDrawablesWithIntrinsicBounds(int,int,int,int)");
    }
    public void setCompoundDrawablesWithIntrinsicBounds(android.graphics.drawable.Drawable p0, android.graphics.drawable.Drawable p1, android.graphics.drawable.Drawable p2, android.graphics.drawable.Drawable p3) {
        throw new droiduin.NotImplemented("android.widget.TextView#setCompoundDrawablesWithIntrinsicBounds(android.graphics.drawable.Drawable,android.graphics.drawable.Drawable,android.graphics.drawable.Drawable,android.graphics.drawable.Drawable)");
    }
    public void setCursorVisible(boolean p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#setCursorVisible(boolean)");
    }
    public void setCustomInsertionActionModeCallback(android.view.ActionMode.Callback p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#setCustomInsertionActionModeCallback(android.view.ActionMode.Callback)");
    }
    public void setCustomSelectionActionModeCallback(android.view.ActionMode.Callback p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#setCustomSelectionActionModeCallback(android.view.ActionMode.Callback)");
    }
    public final void setEditableFactory(android.text.Editable.Factory p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#setEditableFactory(android.text.Editable.Factory)");
    }
    public void setElegantTextHeight(boolean p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#setElegantTextHeight(boolean)");
    }
    public void setEms(int p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#setEms(int)");
    }
    public void setError(CharSequence p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#setError(java.lang.CharSequence)");
    }
    public void setError(CharSequence p0, android.graphics.drawable.Drawable p1) {
        throw new droiduin.NotImplemented("android.widget.TextView#setError(java.lang.CharSequence,android.graphics.drawable.Drawable)");
    }
    public void setExtractedText(android.view.inputmethod.ExtractedText p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#setExtractedText(android.view.inputmethod.ExtractedText)");
    }
    public void setFallbackLineSpacing(boolean p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#setFallbackLineSpacing(boolean)");
    }
    public void setFilters(android.text.InputFilter[] p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#setFilters(android.text.InputFilter[])");
    }
    public void setFirstBaselineToTopHeight(int p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#setFirstBaselineToTopHeight(int)");
    }
    public void setFocusedSearchResultHighlightColor(int p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#setFocusedSearchResultHighlightColor(int)");
    }
    public void setFocusedSearchResultIndex(int p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#setFocusedSearchResultIndex(int)");
    }
    public void setFontFeatureSettings(String p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#setFontFeatureSettings(java.lang.String)");
    }
    public boolean setFontVariationSettings(String p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#setFontVariationSettings(java.lang.String)");
    }
    protected boolean setFrame(int p0, int p1, int p2, int p3) {
        throw new droiduin.NotImplemented("android.widget.TextView#setFrame(int,int,int,int)");
    }
    public void setFreezesText(boolean p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#setFreezesText(boolean)");
    }
    public void setHeight(int p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#setHeight(int)");
    }
    public void setHighlightColor(int p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#setHighlightColor(int)");
    }
    public void setHighlights(android.text.Highlights p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#setHighlights(android.text.Highlights)");
    }
    public void setHorizontallyScrolling(boolean p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#setHorizontallyScrolling(boolean)");
    }
    public void setHyphenationFrequency(int p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#setHyphenationFrequency(int)");
    }
    public void setImeActionLabel(CharSequence p0, int p1) {
        throw new droiduin.NotImplemented("android.widget.TextView#setImeActionLabel(java.lang.CharSequence,int)");
    }
    public void setImeHintLocales(android.os.LocaleList p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#setImeHintLocales(android.os.LocaleList)");
    }
    public void setImeOptions(int p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#setImeOptions(int)");
    }
    public void setInputExtras(int p0) throws java.io.IOException, org.xmlpull.v1.XmlPullParserException {
        throw new droiduin.NotImplemented("android.widget.TextView#setInputExtras(int)");
    }
    public void setInputType(int p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#setInputType(int)");
    }
    public void setJustificationMode(int p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#setJustificationMode(int)");
    }
    public void setKeyListener(android.text.method.KeyListener p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#setKeyListener(android.text.method.KeyListener)");
    }
    public void setLastBaselineToBottomHeight(int p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#setLastBaselineToBottomHeight(int)");
    }
    public void setLetterSpacing(float p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#setLetterSpacing(float)");
    }
    public void setLineBreakStyle(int p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#setLineBreakStyle(int)");
    }
    public void setLineBreakWordStyle(int p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#setLineBreakWordStyle(int)");
    }
    public void setLineHeight(int p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#setLineHeight(int)");
    }
    public void setLineHeight(int p0, float p1) {
        throw new droiduin.NotImplemented("android.widget.TextView#setLineHeight(int,float)");
    }
    public final void setLinkTextColor(int p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#setLinkTextColor(int)");
    }
    public final void setLinkTextColor(android.content.res.ColorStateList p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#setLinkTextColor(android.content.res.ColorStateList)");
    }
    public final void setLinksClickable(boolean p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#setLinksClickable(boolean)");
    }
    public void setLocalePreferredLineHeightForMinimumUsed(boolean p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#setLocalePreferredLineHeightForMinimumUsed(boolean)");
    }
    public void setMarqueeRepeatLimit(int p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#setMarqueeRepeatLimit(int)");
    }
    public void setMaxEms(int p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#setMaxEms(int)");
    }
    public void setMaxHeight(int p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#setMaxHeight(int)");
    }
    public void setMaxWidth(int p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#setMaxWidth(int)");
    }
    public void setMinEms(int p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#setMinEms(int)");
    }
    public void setMinHeight(int p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#setMinHeight(int)");
    }
    public void setMinWidth(int p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#setMinWidth(int)");
    }
    public void setMinimumFontMetrics(android.graphics.Paint.FontMetrics p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#setMinimumFontMetrics(android.graphics.Paint.FontMetrics)");
    }
    public final void setMovementMethod(android.text.method.MovementMethod p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#setMovementMethod(android.text.method.MovementMethod)");
    }
    public void setOnEditorActionListener(android.widget.TextView.OnEditorActionListener p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#setOnEditorActionListener(android.widget.TextView.OnEditorActionListener)");
    }
    public void setPaintFlags(int p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#setPaintFlags(int)");
    }
    public void setPrivateImeOptions(String p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#setPrivateImeOptions(java.lang.String)");
    }
    public void setRawInputType(int p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#setRawInputType(int)");
    }
    public void setScroller(android.widget.Scroller p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#setScroller(android.widget.Scroller)");
    }
    public void setSearchResultHighlightColor(int p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#setSearchResultHighlightColor(int)");
    }
    public void setSearchResultHighlights(int... p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#setSearchResultHighlights(int...)");
    }
    public void setSelectAllOnFocus(boolean p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#setSelectAllOnFocus(boolean)");
    }
    public void setShadowLayer(float p0, float p1, float p2, int p3) {
        throw new droiduin.NotImplemented("android.widget.TextView#setShadowLayer(float,float,float,int)");
    }
    public void setShiftDrawingOffsetForStartOverhang(boolean p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#setShiftDrawingOffsetForStartOverhang(boolean)");
    }
    public final void setShowSoftInputOnFocus(boolean p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#setShowSoftInputOnFocus(boolean)");
    }
    public final void setSpannableFactory(android.text.Spannable.Factory p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#setSpannableFactory(android.text.Spannable.Factory)");
    }
    public void setTextAppearance(int p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#setTextAppearance(int)");
    }
    @Deprecated public void setTextAppearance(android.content.Context p0, int p1) {
        throw new droiduin.NotImplemented("android.widget.TextView#setTextAppearance(android.content.Context,int)");
    }
    public void setTextClassifier(android.view.textclassifier.TextClassifier p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#setTextClassifier(android.view.textclassifier.TextClassifier)");
    }
    public void setTextCursorDrawable(android.graphics.drawable.Drawable p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#setTextCursorDrawable(android.graphics.drawable.Drawable)");
    }
    public void setTextCursorDrawable(int p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#setTextCursorDrawable(int)");
    }
    public void setTextIsSelectable(boolean p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#setTextIsSelectable(boolean)");
    }
    public final void setTextKeepState(CharSequence p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#setTextKeepState(java.lang.CharSequence)");
    }
    public final void setTextKeepState(CharSequence p0, android.widget.TextView.BufferType p1) {
        throw new droiduin.NotImplemented("android.widget.TextView#setTextKeepState(java.lang.CharSequence,android.widget.TextView.BufferType)");
    }
    public void setTextLocale(java.util.Locale p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#setTextLocale(java.util.Locale)");
    }
    public void setTextLocales(android.os.LocaleList p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#setTextLocales(android.os.LocaleList)");
    }
    public void setTextMetricsParams(android.text.PrecomputedText.Params p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#setTextMetricsParams(android.text.PrecomputedText.Params)");
    }
    public void setTextScaleX(float p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#setTextScaleX(float)");
    }
    public void setTextSelectHandle(android.graphics.drawable.Drawable p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#setTextSelectHandle(android.graphics.drawable.Drawable)");
    }
    public void setTextSelectHandle(int p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#setTextSelectHandle(int)");
    }
    public void setTextSelectHandleLeft(android.graphics.drawable.Drawable p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#setTextSelectHandleLeft(android.graphics.drawable.Drawable)");
    }
    public void setTextSelectHandleLeft(int p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#setTextSelectHandleLeft(int)");
    }
    public void setTextSelectHandleRight(android.graphics.drawable.Drawable p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#setTextSelectHandleRight(android.graphics.drawable.Drawable)");
    }
    public void setTextSelectHandleRight(int p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#setTextSelectHandleRight(int)");
    }
    public final void setTransformationMethod(android.text.method.TransformationMethod p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#setTransformationMethod(android.text.method.TransformationMethod)");
    }
    public void setTypeface(android.graphics.Typeface p0, int p1) {
        throw new droiduin.NotImplemented("android.widget.TextView#setTypeface(android.graphics.Typeface,int)");
    }
    public void setTypeface(android.graphics.Typeface p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#setTypeface(android.graphics.Typeface)");
    }
    public void setUseBoundsForWidth(boolean p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#setUseBoundsForWidth(boolean)");
    }
    public void setWidth(int p0) {
        throw new droiduin.NotImplemented("android.widget.TextView#setWidth(int)");
    }
    public static interface OnEditorActionListener {
        public boolean onEditorAction(android.widget.TextView p0, int p1, android.view.KeyEvent p2);
    }
    public static class SavedState extends android.view.View.BaseSavedState {
        public static final android.os.Parcelable.Creator<android.widget.TextView.SavedState> CREATOR = null;
        SavedState() {
            super(droiduin.NotImplemented.<android.os.Parcel>fail("android.widget.TextView.SavedState#<init>()"));
        }
    }
}
