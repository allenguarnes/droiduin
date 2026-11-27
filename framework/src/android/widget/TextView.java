/*
 * Copyright (C) 2006 The Android Open Source Project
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

// Derived from AOSP frameworks/base/core/java/android/widget/TextView.java @ android-15.0.0_r36 (bringPointIntoView, extended paddings, getVerticalOffset, ems widths, baseline heights, search results, moveCursorToVisibleOffset, setExtractedText, isSuggestionsEnabled)

package android.widget;

import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.TypedArray;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.text.BoringLayout;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextDirectionHeuristics;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.Gravity;

/**
 * Displays text. A lean TextView: text and hint, size, color state lists, gravity,
 * min/max lines, single line, ellipsizing, line spacing and font padding, with text
 * appearance styles resolved as on Android. Text is laid out by {@link BoringLayout} (one
 * left-to-right line that fits) or {@link StaticLayout} (high-quality line breaking, bidi), both
 * drawing spans. Links: a movement method (LinkMovementMethod) gets touches, {@code autoLink}
 * runs {@link android.text.util.Linkify}, and spans use the {@code textColorLink} color.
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
        android.R.attr.textColorLink,
        android.R.attr.letterSpacing,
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
        android.R.attr.freezesText,
        android.R.attr.inputType,
        android.R.attr.textColorHighlight,
        android.R.attr.drawableTop,
        android.R.attr.drawableBottom,
        android.R.attr.drawableLeft,
        android.R.attr.drawableRight,
        android.R.attr.drawablePadding,
        android.R.attr.drawableStart,
        android.R.attr.drawableEnd,
        android.R.attr.drawableTint,
        android.R.attr.drawableTintMode,
        android.R.attr.maxLength,
        android.R.attr.textColorLink,
        android.R.attr.autoLink,
        android.R.attr.linksClickable,
        android.R.attr.textIsSelectable,
        android.R.attr.autoSizeTextType,
        android.R.attr.autoSizeStepGranularity,
        android.R.attr.autoSizeMinTextSize,
        android.R.attr.autoSizeMaxTextSize,
        android.R.attr.autoSizePresetSizes,
        android.R.attr.letterSpacing,
        android.R.attr.lineHeight,
        android.R.attr.imeOptions,
        android.R.attr.imeActionLabel,
        android.R.attr.imeActionId,
        android.R.attr.ems,
        android.R.attr.minEms,
        android.R.attr.maxEms,
        android.R.attr.width,
        android.R.attr.minWidth,
        android.R.attr.maxWidth,
        android.R.attr.height,
        android.R.attr.minHeight,
        android.R.attr.maxHeight,
        android.R.attr.firstBaselineToTopHeight,
        android.R.attr.lastBaselineToBottomHeight,
        android.R.attr.justificationMode,
        android.R.attr.textScaleX,
        android.R.attr.elegantTextHeight,
        android.R.attr.privateImeOptions,
        android.R.attr.textSelectHandle,
        android.R.attr.textSelectHandleLeft,
        android.R.attr.textSelectHandleRight,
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
    private static final int A_FREEZES_TEXT = 15;
    private static final int A_INPUT_TYPE = 16;
    private static final int A_TEXT_COLOR_HIGHLIGHT = 17;
    private static final int A_DRAWABLE_TOP = 18;
    private static final int A_DRAWABLE_BOTTOM = 19;
    private static final int A_DRAWABLE_LEFT = 20;
    private static final int A_DRAWABLE_RIGHT = 21;
    private static final int A_DRAWABLE_PADDING = 22;
    private static final int A_DRAWABLE_START = 23;
    private static final int A_DRAWABLE_END = 24;
    private static final int A_DRAWABLE_TINT = 25;
    private static final int A_DRAWABLE_TINT_MODE = 26;
    private static final int A_MAX_LENGTH = 27;
    private static final int A_TEXT_COLOR_LINK = 28;
    private static final int A_AUTO_LINK = 29;
    private static final int A_LINKS_CLICKABLE = 30;
    private static final int A_TEXT_IS_SELECTABLE = 31;
    private static final int A_AUTO_SIZE_TEXT_TYPE = 32;
    private static final int A_AUTO_SIZE_STEP_GRANULARITY = 33;
    private static final int A_AUTO_SIZE_MIN_TEXT_SIZE = 34;
    private static final int A_AUTO_SIZE_MAX_TEXT_SIZE = 35;
    private static final int A_AUTO_SIZE_PRESET_SIZES = 36;
    private static final int A_LETTER_SPACING = 37;
    private static final int A_LINE_HEIGHT = 38;
    private static final int A_IME_OPTIONS = 39;
    private static final int A_IME_ACTION_LABEL = 40;
    private static final int A_IME_ACTION_ID = 41;
    private static final int A_EMS = 42;
    private static final int A_MIN_EMS = 43;
    private static final int A_MAX_EMS = 44;
    private static final int A_WIDTH = 45;
    private static final int A_MIN_WIDTH = 46;
    private static final int A_MAX_WIDTH = 47;
    private static final int A_HEIGHT = 48;
    private static final int A_MIN_HEIGHT = 49;
    private static final int A_MAX_HEIGHT = 50;
    private static final int A_FIRST_BASELINE_TO_TOP_HEIGHT = 51;
    private static final int A_LAST_BASELINE_TO_BOTTOM_HEIGHT = 52;
    private static final int A_JUSTIFICATION_MODE = 53;
    private static final int A_TEXT_SCALE_X = 54;
    private static final int A_ELEGANT_TEXT_HEIGHT = 55;
    private static final int A_PRIVATE_IME_OPTIONS = 56;
    private static final int A_TEXT_SELECT_HANDLE = 57;
    private static final int A_TEXT_SELECT_HANDLE_LEFT = 58;
    private static final int A_TEXT_SELECT_HANDLE_RIGHT = 59;
    /** Content width of a horizontally scrolling line when auto-sizing (AOSP). */
    private static final int VERY_WIDE = 1024 * 1024;
    private static final android.text.InputFilter[] NO_FILTERS = new android.text.InputFilter[0];
    private static final android.text.Spanned EMPTY_SPANNED = new android.text.SpannedString("");
    private static final int DEFAULT_HIGHLIGHT_COLOR = 0x6633B5E5;
    /** {@code android:ellipsize="end"}. */
    private static final int ELLIPSIZE_END = 3;

    private CharSequence mText = "";
    private android.text.InputFilter[] mFilters = NO_FILTERS;
    private android.text.Editable.Factory mEditableFactory =
            android.text.Editable.Factory.getInstance();
    private android.text.Spannable.Factory mSpannableFactory =
            android.text.Spannable.Factory.getInstance();
    private java.util.ArrayList<android.text.TextWatcher> mListeners;
    private ChangeWatcher mChangeWatcher;
    private boolean mCursorVisible = true;
    private boolean mFreezesText;
    private android.text.method.MovementMethod mMovement;
    private int mHighlightColor = DEFAULT_HIGHLIGHT_COLOR;
    /** Cursor blink, selection and clipboard of editable text; null until text is editable. */
    private Editor mEditor;
    /** Compound drawables: left, top, right, bottom (start/end map to left/right: LTR only). */
    private final Drawable[] mDrawables = new Drawable[4];
    private int mDrawablePadding;
    /** Compound drawable tint (AOSP {@code Drawables.mTintList} and friends). */
    private ColorStateList mDrawableTintList;
    private android.graphics.BlendMode mDrawableBlendMode;
    private boolean mHasDrawableTint;
    private boolean mHasDrawableTintMode;
    private android.text.method.TransformationMethod mTransformation;
    private CharSequence mTransformed;
    private boolean mAllCaps;
    private android.text.method.KeyListener mKeyListener;
    private int mInputType = -1;
    /** {@link #setTextLocales}; null follows the default locales. */
    private android.os.LocaleList mTextLocales;
    private boolean mShowSoftInputOnFocus = true;
    private int mImeOptions;
    private android.os.LocaleList mImeHintLocales;
    /** {@link #setImeActionLabel}: the custom IME action reported in the EditorInfo. */
    private CharSequence mImeActionLabel;
    private int mImeActionId;
    /** Open {@link #beginBatchEdit}s; the input method hears of changes when they close. */
    private int mBatchEditNesting;
    private boolean mImeUpdatePending;
    private OnEditorActionListener mEditorActionListener;
    /** Width bounds, in pixels or, when the matching flag is set, in ems (line heights). */
    private int mMinWidth;
    private int mMaxWidth = Integer.MAX_VALUE;
    private boolean mMinWidthEms;
    private boolean mMaxWidthEms;
    /** Height bounds in pixels; the lines mode is mMinLines/mMaxLines. */
    private int mMinHeightPx;
    private int mMaxHeightPx = Integer.MAX_VALUE;
    private CharSequence mHint;
    private ColorStateList mTextColor;
    private ColorStateList mHintTextColor;
    private ColorStateList mLinkTextColor;
    private int mAutoLinkMask;
    private boolean mLinksClickable = true;
    private int mCurTextColor;
    private int mCurHintTextColor;
    private float mTextSize = DEFAULT_TEXT_SIZE_PX;
    /** The unit the text size was last set in ({@link TypedValue} COMPLEX_UNIT_*), or -1. */
    private int mTextSizeUnit = -1;
    private int mGravity = Gravity.TOP | Gravity.START;
    private int mMaxLines = Integer.MAX_VALUE;
    private int mMinLines;
    private boolean mSingleLine;
    private float mShadowRadius, mShadowDx, mShadowDy;
    private int mShadowColor;
    /** Lines are laid out unwrapped and scroll sideways (single line; setHorizontallyScrolling). */
    private boolean mHorizontallyScrolling;
    private TextUtils.TruncateAt mEllipsize;
    private float mSpacingMult = 1.0f;
    private float mSpacingAdd;
    /** Paint letter spacing in ems. */
    private float mLetterSpacing;
    private int mBreakStrategy = Layout.BREAK_STRATEGY_HIGH_QUALITY;
    private int mHyphenationFrequency = Layout.HYPHENATION_FREQUENCY_NONE;
    private int mJustificationMode = Layout.JUSTIFICATION_MODE_NONE;
    private boolean mIncludePad = true;
    /** AOSP: on for apps targeting API 28 and later; line heights cover fallback fonts. */
    private boolean mUseFallbackLineSpacing;

    private final TextViewAutoSizer mAutoSizer = new TextViewAutoSizer(this);

    /** Created on first text measurement, so EXACTLY-sized views never need one to lay out. */
    private TextPaint mPaint;
    private boolean mPaintDirty = true;

    /** The text layout for content width {@link #mLayoutWidth}; null until needed. */
    private Layout mLayout;
    private int mLayoutWidth = -1;
    /** The {@link #setError} message, and what its icon and tooltip replaced. */
    private CharSequence mError;
    private Drawable mErrorReplacedDrawable;
    private CharSequence mErrorReplacedTooltip;
    /** onMeasure ran: {@link #getLayout} answers even before the view is laid out. */
    private boolean mMeasured;
    private BoringLayout.Metrics mBoring;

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
        final android.content.pm.ApplicationInfo app = context.getApplicationInfo();
        mUseFallbackLineSpacing = app != null
                && app.targetSdkVersion >= android.os.Build.VERSION_CODES.P;
        final android.content.res.Resources.Theme theme = context.getTheme();
        TypedArray a = theme.obtainStyledAttributes(attrs, TEXT_VIEW_ATTRS, defStyleAttr,
                defStyleRes);
        // The text appearance first; the view's own attributes override it.
        final int ap = a.getResourceId(A_TEXT_APPEARANCE, 0);
        if (ap != 0) {
            TypedArray appearance = theme.obtainStyledAttributes(ap, APPEARANCE_ATTRS);
            readTextAppearance(appearance, 0, 1, 2, 3, 4);
            appearance.recycle();
        }
        readTextAppearance(a, A_TEXT_SIZE, A_TEXT_COLOR, A_TEXT_COLOR_HINT, A_TEXT_COLOR_LINK,
                A_LETTER_SPACING);

        CharSequence text = "";
        Drawable left = null, top = null, right = null, bottom = null, start = null, end = null;
        int inputType = -1;
        int lines = -1;
        int lineHeight = -1;
        int firstBaselineToTopHeight = -1;
        int lastBaselineToBottomHeight = -1;
        boolean singleLine = false;
        boolean selectable = false;
        int autoSizeType = AUTO_SIZE_TEXT_TYPE_NONE;
        float autoSizeMinTextSizeInPx = TextViewAutoSizer.UNSET;
        float autoSizeMaxTextSizeInPx = TextViewAutoSizer.UNSET;
        float autoSizeStepGranularityInPx = TextViewAutoSizer.UNSET;
        TypedArray autoSizePresets = null;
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
                case A_LINE_HEIGHT:
                    lineHeight = a.getDimensionPixelSize(attr, -1);
                    break;
                case A_INCLUDE_FONT_PADDING:
                    mIncludePad = a.getBoolean(attr, true);
                    break;
                case A_FREEZES_TEXT:
                    mFreezesText = a.getBoolean(attr, false);
                    break;
                case A_INPUT_TYPE:
                    inputType = a.getInt(attr, android.text.InputType.TYPE_NULL);
                    break;
                case A_TEXT_COLOR_HIGHLIGHT:
                    mHighlightColor = a.getColor(attr, DEFAULT_HIGHLIGHT_COLOR);
                    break;
                case A_DRAWABLE_TOP:
                    top = a.getDrawable(attr);
                    break;
                case A_DRAWABLE_BOTTOM:
                    bottom = a.getDrawable(attr);
                    break;
                case A_DRAWABLE_LEFT:
                    left = a.getDrawable(attr);
                    break;
                case A_DRAWABLE_RIGHT:
                    right = a.getDrawable(attr);
                    break;
                case A_DRAWABLE_PADDING:
                    mDrawablePadding = a.getDimensionPixelSize(attr, 0);
                    break;
                case A_DRAWABLE_START:
                    start = a.getDrawable(attr);
                    break;
                case A_DRAWABLE_END:
                    end = a.getDrawable(attr);
                    break;
                case A_DRAWABLE_TINT:
                    mDrawableTintList = a.getColorStateList(attr);
                    mHasDrawableTint = true;
                    break;
                case A_DRAWABLE_TINT_MODE: {
                    final PorterDuff.Mode mode = Drawable.parseTintMode(a.getInt(attr, -1), null);
                    mDrawableBlendMode = mode != null ? Drawable.blendOf(mode) : null;
                    mHasDrawableTintMode = true;
                    break;
                }
                case A_MAX_LENGTH:
                    final int maxLength = a.getInt(attr, -1);
                    if (maxLength >= 0) {
                        mFilters = new android.text.InputFilter[] {
                            new android.text.InputFilter.LengthFilter(maxLength)
                        };
                    }
                    break;
                case A_AUTO_LINK:
                    mAutoLinkMask = a.getInt(attr, 0);
                    break;
                case A_LINKS_CLICKABLE:
                    mLinksClickable = a.getBoolean(attr, true);
                    break;
                case A_TEXT_IS_SELECTABLE:
                    selectable = a.getBoolean(attr, false);
                    break;
                case A_AUTO_SIZE_TEXT_TYPE:
                    autoSizeType = a.getInt(attr, AUTO_SIZE_TEXT_TYPE_NONE);
                    break;
                case A_AUTO_SIZE_STEP_GRANULARITY:
                    autoSizeStepGranularityInPx = a.getDimension(attr, TextViewAutoSizer.UNSET);
                    break;
                case A_AUTO_SIZE_MIN_TEXT_SIZE:
                    autoSizeMinTextSizeInPx = a.getDimension(attr, TextViewAutoSizer.UNSET);
                    break;
                case A_AUTO_SIZE_MAX_TEXT_SIZE:
                    autoSizeMaxTextSizeInPx = a.getDimension(attr, TextViewAutoSizer.UNSET);
                    break;
                case A_IME_OPTIONS:
                    mImeOptions = a.getInt(attr, mImeOptions);
                    break;
                case A_IME_ACTION_LABEL:
                    mImeActionLabel = a.getText(attr);
                    break;
                case A_IME_ACTION_ID:
                    mImeActionId = a.getInt(attr, mImeActionId);
                    break;
                case A_EMS:
                    setEms(a.getInt(attr, -1));
                    break;
                case A_MIN_EMS:
                    setMinEms(a.getInt(attr, -1));
                    break;
                case A_MAX_EMS:
                    setMaxEms(a.getInt(attr, -1));
                    break;
                case A_WIDTH:
                    setWidth(a.getDimensionPixelSize(attr, -1));
                    break;
                case A_MIN_WIDTH:
                    setMinWidth(a.getDimensionPixelSize(attr, -1));
                    break;
                case A_MAX_WIDTH:
                    setMaxWidth(a.getDimensionPixelSize(attr, -1));
                    break;
                case A_HEIGHT:
                    setHeight(a.getDimensionPixelSize(attr, -1));
                    break;
                case A_MIN_HEIGHT:
                    setMinHeight(a.getDimensionPixelSize(attr, -1));
                    break;
                case A_MAX_HEIGHT:
                    setMaxHeight(a.getDimensionPixelSize(attr, -1));
                    break;
                case A_FIRST_BASELINE_TO_TOP_HEIGHT:
                    firstBaselineToTopHeight = a.getDimensionPixelSize(attr, -1);
                    break;
                case A_LAST_BASELINE_TO_BOTTOM_HEIGHT:
                    lastBaselineToBottomHeight = a.getDimensionPixelSize(attr, -1);
                    break;
                case A_JUSTIFICATION_MODE:
                    mJustificationMode = a.getInt(attr, Layout.JUSTIFICATION_MODE_NONE);
                    break;
                case A_TEXT_SCALE_X:
                    setTextScaleX(a.getFloat(attr, 1.0f));
                    break;
                case A_ELEGANT_TEXT_HEIGHT:
                    setElegantTextHeight(a.getBoolean(attr, false));
                    break;
                case A_PRIVATE_IME_OPTIONS:
                    setPrivateImeOptions(a.getString(attr));
                    break;
                case A_TEXT_SELECT_HANDLE:
                    mTextSelectHandleRes = a.getResourceId(attr, 0);
                    break;
                case A_TEXT_SELECT_HANDLE_LEFT:
                    mTextSelectHandleLeftRes = a.getResourceId(attr, 0);
                    break;
                case A_TEXT_SELECT_HANDLE_RIGHT:
                    mTextSelectHandleRightRes = a.getResourceId(attr, 0);
                    break;
                case A_AUTO_SIZE_PRESET_SIZES: {
                    final int id = a.getResourceId(attr, 0);
                    if (id > 0) {
                        autoSizePresets = a.getResources().obtainTypedArray(id);
                    }
                    break;
                }
                default:
                    break;
            }
        }
        a.recycle();
        // Start/end win over left/right (LTR only).
        if (start != null) {
            left = start;
        }
        if (end != null) {
            right = end;
        }
        if (left != null || top != null || right != null || bottom != null) {
            setCompoundDrawablesWithIntrinsicBounds(left, top, right, bottom);
        }
        if (lines >= 0) {
            mMinLines = mMaxLines = lines;
        }
        if (lineHeight >= 0) {
            setLineHeight(lineHeight);
        }
        if (firstBaselineToTopHeight >= 0) {
            setFirstBaselineToTopHeight(firstBaselineToTopHeight);
        }
        if (lastBaselineToBottomHeight >= 0) {
            setLastBaselineToBottomHeight(lastBaselineToBottomHeight);
        }
        if (singleLine) {
            mSingleLine = true;
            mHorizontallyScrolling = true;
            mMaxLines = 1;
        }
        if (mTextColor == null) {
            mTextColor = ColorStateList.valueOf(0xFF000000);
        }
        mAutoSizer.configureFromXml(autoSizeType, autoSizeMinTextSizeInPx,
                autoSizeMaxTextSizeInPx, autoSizeStepGranularityInPx, autoSizePresets,
                getResources().getDisplayMetrics());
        if (autoSizePresets != null) {
            autoSizePresets.recycle();
        }
        updateTextColors();
        if (inputType > 0) {
            // AOSP: a text input type makes the TextView editable; one line unless multi-line.
            setInputType(inputType);
            if ((inputType & android.text.InputType.TYPE_MASK_CLASS)
                    == android.text.InputType.TYPE_CLASS_TEXT
                    && (inputType & android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE) == 0) {
                mSingleLine = true;
                mHorizontallyScrolling = true;
                mMaxLines = 1;
            }
        } else if (getDefaultEditable()) {
            mKeyListener = android.text.method.TextKeyListener.getInstance();
        }
        if (getDefaultEditable() || mKeyListener != null) {
            mMovement = getDefaultMovementMethod();
        }
        setText(text);
        if (selectable) {
            setTextIsSelectable(true);
        }
        // AOSP: text views are in the accessibility tree unless told otherwise.
        if (getImportantForAccessibility() == IMPORTANT_FOR_ACCESSIBILITY_AUTO) {
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        }
    }

    private void readTextAppearance(TypedArray a, int size, int color, int hint, int link,
            int letterSpacing) {
        if (a.hasValue(letterSpacing)) {
            mLetterSpacing = a.getFloat(letterSpacing, 0);
            mPaintDirty = true;
        }
        if (a.hasValue(link)) {
            mLinkTextColor = a.getColorStateList(link);
        }
        if (a.hasValue(size)) {
            mTextSize = a.getDimensionPixelSize(size, (int) mTextSize);
            mTextSizeUnit = a.peekValue(size).getComplexUnit();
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
        // AOSP: the filters (android:maxLength's LengthFilter among them) apply to any new
        // text, editable or not.
        for (android.text.InputFilter filter : mFilters) {
            CharSequence out = filter.filter(text, 0, text.length(), EMPTY_SPANNED, 0, 0);
            if (out != null) {
                text = out;
            }
        }
        if (type == BufferType.EDITABLE || getDefaultEditable() || mKeyListener != null) {
            android.text.Editable editable = mEditableFactory.newEditable(text);
            editable.setFilters(mFilters);
            text = editable;
        } else if (type == BufferType.SPANNABLE || mMovement != null) {
            text = mSpannableFactory.newSpannable(text);
        }
        final CharSequence old = mText;
        if (mAutoLinkMask != 0) {
            // AOSP: linkify a spannable copy; links make the text spannable and clickable.
            android.text.Spannable s2 = text instanceof android.text.Spannable sp ? sp
                    : mSpannableFactory.newSpannable(text);
            if (android.text.util.Linkify.addLinks(s2, mAutoLinkMask)) {
                text = s2;
                if (mLinksClickable && !(text instanceof android.text.Editable)
                        && mMovement == null) {
                    // Set directly: setMovementMethod would set the text again.
                    mMovement = android.text.method.LinkMovementMethod.getInstance();
                    setFocusable(true);
                    setClickable(true);
                    setLongClickable(true);
                }
            }
        }
        final int oldLength = old.length();
        sendBeforeTextChanged(old, 0, oldLength, text.length());
        if (old instanceof android.text.Spannable sp && mChangeWatcher != null) {
            sp.removeSpan(mChangeWatcher);
        }
        mText = text;
        if (text instanceof android.text.Spannable sp) {
            if (mChangeWatcher == null) {
                mChangeWatcher = new ChangeWatcher();
            }
            // As on Android: the watcher spans the text and runs after other watchers.
            sp.setSpan(mChangeWatcher, 0, text.length(), android.text.Spanned.SPAN_INCLUSIVE_INCLUSIVE
                    | (100 << android.text.Spanned.SPAN_PRIORITY_SHIFT));
            if (text instanceof android.text.Editable) {
                if (mEditor == null) {
                    mEditor = new Editor(this);
                }
                // ArrowKeyMovementMethod.initialize: the cursor starts at the beginning.
                android.text.Selection.setSelection(sp, 0);
            }
        }
        textChangedCheckingSize();
        sendOnTextChanged(text, 0, oldLength, text.length());
        onTextChanged(text, 0, oldLength, text.length());
        sendAfterTextChanged(text);
        if (mText instanceof android.text.Editable) {
            sendTextChangedEvent(old, 0, oldLength, text.length());
        } else {
            notifyAccessibilityStateChanged(
                    android.view.accessibility.AccessibilityEvent.CONTENT_CHANGE_TYPE_TEXT);
        }
    }

    private void sendBeforeTextChanged(CharSequence text, int start, int before, int after) {
        if (mListeners != null) {
            for (int i = 0; i < mListeners.size(); i++) {
                mListeners.get(i).beforeTextChanged(text, start, before, after);
            }
        }
    }

    private void sendOnTextChanged(CharSequence text, int start, int before, int after) {
        if (mListeners != null) {
            for (int i = 0; i < mListeners.size(); i++) {
                mListeners.get(i).onTextChanged(text, start, before, after);
            }
        }
    }

    private void sendAfterTextChanged(CharSequence text) {
        if (mListeners != null && text instanceof android.text.Editable e) {
            for (int i = 0; i < mListeners.size(); i++) {
                mListeners.get(i).afterTextChanged(e);
            }
        }
    }

    /**
     * Watches editable text (AOSP {@code TextView.ChangeWatcher}): edits relayout and reach
     * the {@link android.text.TextWatcher}s, selection moves redraw the cursor.
     */
    private final class ChangeWatcher implements android.text.TextWatcher,
            android.text.SpanWatcher {
        /** The text before an edit, while assistive technologies listen to edits. */
        private String mBeforeText;

        @Override
        public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            if (android.view.accessibility.AccessibilityManager.wants(
                    android.view.accessibility.AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED)) {
                mBeforeText = s.toString();
            }
            sendBeforeTextChanged(s, start, count, after);
        }

        @Override
        public void onTextChanged(CharSequence s, int start, int before, int count) {
            textChanged();
            sendOnTextChanged(s, start, before, count);
            TextView.this.onTextChanged(s, start, before, count);
            imeChanged();
            if (mBeforeText != null) {
                sendTextChangedEvent(mBeforeText, start, before, count);
                mBeforeText = null;
            }
        }

        @Override
        public void afterTextChanged(android.text.Editable s) {
            sendAfterTextChanged(s);
        }

        @Override
        public void onSpanAdded(android.text.Spannable text, Object what, int start, int end) {
            spanChanged(text, what);
        }

        @Override
        public void onSpanRemoved(android.text.Spannable text, Object what, int start, int end) {
            spanChanged(text, what);
        }

        @Override
        public void onSpanChanged(android.text.Spannable text, Object what, int ostart, int oend,
                int nstart, int nend) {
            spanChanged(text, what);
        }

        private void spanChanged(android.text.Spannable text, Object what) {
            if (what == android.text.Selection.SELECTION_END
                    || what == android.text.Selection.SELECTION_START) {
                if (mEditor != null) {
                    mEditor.makeBlink();
                }
                invalidate();
                imeChanged();
                // AOSP: once both ends are set (Selection sets the start as intermediate).
                if ((text.getSpanFlags(what) & android.text.Spanned.SPAN_INTERMEDIATE) == 0) {
                    onSelectionChanged(getSelectionStart(), getSelectionEnd());
                }
            } else if (what instanceof android.text.style.UpdateLayout
                    || what instanceof android.text.style.ParagraphStyle
                    || what instanceof android.text.style.MetricAffectingSpan) {
                textChangedCheckingSize();
            } else if (what instanceof android.text.style.UpdateAppearance
                    || what instanceof android.text.style.CharacterStyle) {
                invalidate();
            }
        }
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
        if (!(mText instanceof android.text.Editable)) {
            setText(mText, BufferType.EDITABLE);
        }
        ((android.text.Editable) mText).append(text, start, end);
    }

    public CharSequence getHint() {
        return mHint;
    }

    public final void setHint(CharSequence hint) {
        mHint = hint;
        if (mText.length() == 0) {
            textChangedCheckingSize();
        }
    }

    public final void setHint(int resid) {
        setHint(getContext().getResources().getText(resid));
    }

    /** The text or selection changed: the input method hears of it after the batch edit. */
    private void imeChanged() {
        if (mBatchEditNesting > 0) {
            mImeUpdatePending = true;
        } else {
            reportToIme();
        }
    }

    private void reportToIme() {
        mImeUpdatePending = false;
        final android.view.inputmethod.InputMethodManager imm =
                android.view.inputmethod.InputMethodManager.get();
        if (!imm.isActive(this)) {
            return;
        }
        int composingStart = -1;
        int composingEnd = -1;
        if (mText instanceof android.text.Spannable sp) {
            composingStart = android.view.inputmethod.BaseInputConnection.getComposingSpanStart(sp);
            composingEnd = android.view.inputmethod.BaseInputConnection.getComposingSpanEnd(sp);
        }
        imm.updateSelection(this, getSelectionStart(), getSelectionEnd(), composingStart,
                composingEnd);
    }

    /** AOSP: an editor with an input type that is not {@code TYPE_NULL}. */
    @Override
    public boolean onCheckIsTextEditor() {
        return mEditor != null && mKeyListener != null
                && getInputType() != android.text.InputType.TYPE_NULL;
    }

    /**
     * AOSP: the editor's attributes (input type, IME options with a default Next or Done
     * action, the custom action label and id, hint, selection) and a connection editing its {@link android.text.Editable}.
     */
    @Override
    public android.view.inputmethod.InputConnection onCreateInputConnection(
            android.view.inputmethod.EditorInfo outAttrs) {
        if (!onCheckIsTextEditor() || !isEnabled()
                || !(mText instanceof android.text.Editable)) {
            return null;
        }
        final int inputType = getInputType();
        outAttrs.inputType = inputType;
        outAttrs.imeOptions = mImeOptions;
        if ((outAttrs.imeOptions & android.view.inputmethod.EditorInfo.IME_MASK_ACTION)
                == android.view.inputmethod.EditorInfo.IME_ACTION_UNSPECIFIED) {
            outAttrs.imeOptions |= focusSearch(FOCUS_DOWN) != null
                    ? android.view.inputmethod.EditorInfo.IME_ACTION_NEXT
                    : android.view.inputmethod.EditorInfo.IME_ACTION_DONE;
        }
        if ((inputType & (android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | android.text.InputType.TYPE_TEXT_FLAG_IME_MULTI_LINE)) != 0) {
            outAttrs.imeOptions |= android.view.inputmethod.EditorInfo.IME_FLAG_NO_ENTER_ACTION;
        }
        outAttrs.actionLabel = mImeActionLabel;
        outAttrs.hintLocales = mImeHintLocales;
        outAttrs.actionId = mImeActionId;
        outAttrs.hintText = getHint();
        outAttrs.privateImeOptions = mPrivateImeOptions;
        outAttrs.extras = mInputExtras;
        outAttrs.initialSelStart = getSelectionStart();
        outAttrs.initialSelEnd = getSelectionEnd();
        return new droiduin.view.EditableInputConnection(this);
    }

    private void textChanged() {
        mTransformed = null;
        mLayoutWidth = -1;
        requestLayout();
        invalidate();
    }

    /**
     * AOSP {@code checkForRelayout}, after the text (or the hint shown for it) changed: a laid
     * out view whose width can't change (not wrap_content, or equal minimum and maximum widths)
     * and whose height is fixed or stays the same gets its new layout without a layout pass.
     * Otherwise, as {@link #textChanged}, it requests one. A player's ticking time text then
     * doesn't lay out the whole window on every update.
     */
    private void textChangedCheckingSize() {
        final android.view.ViewGroup.LayoutParams lp = getLayoutParams();
        final int width = getWidth() - getCompoundPaddingLeft() - getCompoundPaddingRight();
        if (lp == null || width <= 0 || !isLaidOut() || isLayoutRequested()
                || mEllipsize == TextUtils.TruncateAt.MARQUEE
                || (lp.width == android.view.ViewGroup.LayoutParams.WRAP_CONTENT
                        && (mMaxWidthEms != mMinWidthEms || mMaxWidth != mMinWidth))) {
            textChanged();
            return;
        }
        // The current layout still has the old text.
        final int oldHeight = mLayoutWidth == width && mLayout != null ? desiredHeight() : -1;
        mTransformed = null;
        makeLayout(width);
        final boolean fixedHeight = lp.height != android.view.ViewGroup.LayoutParams.WRAP_CONTENT
                && lp.height != android.view.ViewGroup.LayoutParams.MATCH_PARENT;
        if (fixedHeight || (oldHeight >= 0 && desiredHeight() == oldHeight)) {
            autoSizeText();
            invalidate();
        } else {
            requestLayout();
            invalidate();
        }
    }

    public float getTextSize() {
        return mTextSize;
    }

    public void setTextSize(float size) {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, size);
    }

    /** A no-op while auto-sizing, as on Android. */
    public void setTextSize(int unit, float size) {
        if (mAutoSizer.isEnabled()) {
            return;
        }
        mTextSizeUnit = unit;
        float px = TypedValue.applyDimension(unit, size,
                getContext().getResources().getDisplayMetrics());
        if (px != mTextSize) {
            mTextSize = px;
            mPaintDirty = true;
            // Do not auto-size right after setting the text size (AOSP).
            mAutoSizer.skipNext();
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
        final int[] state = getDrawableState();
        for (Drawable d : mDrawables) {
            if (d != null && d.isStateful() && d.setState(state)) {
                invalidate();
            }
        }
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

    /** AOSP applySingleLine: one unwrapped, sideways-scrolling line, or wrapped lines. */
    public void setSingleLine(boolean singleLine) {
        mSingleLine = singleLine;
        mHorizontallyScrolling = singleLine;
        mMaxLines = singleLine ? 1 : Integer.MAX_VALUE;
        textChanged();
    }

    public android.text.TextUtils.TruncateAt getEllipsize() {
        return mEllipsize;
    }

    /** START and MIDDLE apply to single-line text only, as on Android; MARQUEE does not scroll. */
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

    // ---------------------------------------------------------------------------------------
    // Accessibility (AOSP's TextView overrides of the View internals)

    /** AOSP {@code hasPasswordTransformationMethod}, or a password input type. */
    private boolean isPasswordForAccessibility() {
        if (mTransformation instanceof android.text.method.PasswordTransformationMethod) {
            return true;
        }
        final int type = getInputType();
        final int variation = type & (android.text.InputType.TYPE_MASK_CLASS
                | android.text.InputType.TYPE_MASK_VARIATION);
        return variation == (android.text.InputType.TYPE_CLASS_TEXT
                        | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD)
                || variation == (android.text.InputType.TYPE_CLASS_TEXT
                        | android.text.InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD)
                || variation == (android.text.InputType.TYPE_CLASS_NUMBER
                        | android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD);
    }

    private void notifyAccessibilityStateChanged(int changeType) {
        if (android.view.accessibility.AccessibilityManager.wants(
                android.view.accessibility.AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)
                && isAttachedToWindow()) {
            final android.view.accessibility.AccessibilityEvent event =
                    android.view.accessibility.AccessibilityEvent.obtain(
                            android.view.accessibility.AccessibilityEvent
                                    .TYPE_WINDOW_CONTENT_CHANGED);
            event.setContentChangeTypes(changeType);
            sendAccessibilityEventUnchecked(event);
        }
    }

    /** AOSP {@code sendAccessibilityEventTypeViewTextChanged}. */
    private void sendTextChangedEvent(CharSequence before, int from, int removed, int added) {
        if (!android.view.accessibility.AccessibilityManager.wants(
                android.view.accessibility.AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED)) {
            return;
        }
        final android.view.accessibility.AccessibilityEvent event =
                android.view.accessibility.AccessibilityEvent.obtain(
                        android.view.accessibility.AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED);
        event.setFromIndex(from);
        event.setRemovedCount(removed);
        event.setAddedCount(added);
        event.setBeforeText(before != null ? before.toString() : null);
        sendAccessibilityEventUnchecked(event);
    }

    @Override
    @droiduin.Internal
    public void onInitializeAccessibilityEventInternal(
            android.view.accessibility.AccessibilityEvent event) {
        super.onInitializeAccessibilityEventInternal(event);
        event.setPassword(isPasswordForAccessibility());
        if (event.getEventType()
                == android.view.accessibility.AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED) {
            event.setFromIndex(getSelectionStart());
            event.setToIndex(getSelectionEnd());
            event.setItemCount(mText.length());
        }
    }

    @Override
    @droiduin.Internal
    public void onPopulateAccessibilityEventInternal(
            android.view.accessibility.AccessibilityEvent event) {
        super.onPopulateAccessibilityEventInternal(event);
        if (!isPasswordForAccessibility() && mText.length() > 0) {
            event.getText().add(mText);
        }
    }

    @Override
    @droiduin.Internal
    public void onInitializeAccessibilityNodeInfoInternal(
            android.view.accessibility.AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfoInternal(info);
        final boolean editable = mText instanceof android.text.Editable;
        info.setPassword(isPasswordForAccessibility());
        final boolean showingHint = mText.length() == 0 && mHint != null && mHint.length() > 0;
        info.setText(showingHint ? mHint : mText);
        info.setHintText(mHint);
        info.setShowingHintText(showingHint);
        if (editable) {
            info.setEditable(true);
            info.setInputType(getInputType());
            info.setMultiLine((getInputType()
                    & android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE) != 0);
            if (isEnabled()) {
                info.addAction(android.view.accessibility.AccessibilityNodeInfo
                        .AccessibilityAction.ACTION_SET_TEXT);
            }
        }
        if (mText.length() > 0) {
            info.addAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_SET_SELECTION);
            info.setTextSelectable(isTextSelectable() || editable);
        }
        info.setTextSelection(getSelectionStart(), getSelectionEnd());
        if (isFocused() && mEditor != null) {
            if (getSelectionStart() != getSelectionEnd()) {
                info.addAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_COPY);
                if (editable) {
                    info.addAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CUT);
                }
            }
            if (editable) {
                info.addAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_PASTE);
            }
        }
    }

    @Override
    @droiduin.Internal
    public boolean performAccessibilityActionInternal(int action, android.os.Bundle arguments) {
        switch (action) {
            case android.view.accessibility.AccessibilityNodeInfo.ACTION_SET_TEXT: {
                if (!isEnabled() || !(mText instanceof android.text.Editable)) {
                    return false;
                }
                setText(arguments != null ? arguments.getCharSequence(android.view.accessibility
                        .AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE) : null);
                if (mText instanceof android.text.Spannable sp && mText.length() > 0) {
                    android.text.Selection.setSelection(sp, mText.length());
                }
                return true;
            }
            case android.view.accessibility.AccessibilityNodeInfo.ACTION_SET_SELECTION: {
                if (!(mText instanceof android.text.Spannable sp)) {
                    return false;
                }
                final int start = arguments != null ? arguments.getInt(android.view.accessibility
                        .AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, -1) : -1;
                final int end = arguments != null ? arguments.getInt(android.view.accessibility
                        .AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, -1) : -1;
                if (start == -1 && end == -1) {
                    android.text.Selection.removeSelection(sp);
                    return true;
                }
                if (start >= 0 && start <= end && end <= mText.length()) {
                    if (!isFocused() && isFocusable()) {
                        requestFocus();
                    }
                    android.text.Selection.setSelection(sp, start, end);
                    return true;
                }
                return false;
            }
            case android.view.accessibility.AccessibilityNodeInfo.ACTION_COPY:
                return isFocused() && onTextContextMenuItem(android.R.id.copy);
            case android.view.accessibility.AccessibilityNodeInfo.ACTION_CUT:
                return isFocused() && onTextContextMenuItem(android.R.id.cut);
            case android.view.accessibility.AccessibilityNodeInfo.ACTION_PASTE:
                return isFocused() && onTextContextMenuItem(android.R.id.paste);
            default:
                return super.performAccessibilityActionInternal(action, arguments);
        }
    }

    @Override
    public boolean onPreDraw() {
        return true;
    }

    // ---------------------------------------------------------------------------------------
    // Text measurement and layout

    private CharSequence displayText() {
        CharSequence t = mText.length() == 0 && mHint != null ? mHint : transformedText();
        return mSingleLine ? singleLine(t) : t;
    }

    /** SingleLineTransformationMethod: line feeds show as spaces; spans are kept. */
    private static CharSequence singleLine(CharSequence t) {
        if (!(t instanceof android.text.Spanned sp)) {
            return t.toString().replace('\n', ' ');
        }
        if (TextUtils.indexOf(t, '\n') < 0) {
            return t;
        }
        android.text.SpannableString s = new android.text.SpannableString(
                t.toString().replace('\n', ' '));
        TextUtils.copySpansFrom(sp, 0, t.length(), Object.class, s, 0);
        return s;
    }

    /** The text through the transformation method (cached until the text changes). */
    private CharSequence transformedText() {
        if (mTransformation == null) {
            return mText;
        }
        if (mTransformed == null) {
            mTransformed = mTransformation.getTransformation(mText, this);
        }
        return mTransformed;
    }

    private TextPaint paint() {
        if (mPaint == null) {
            mPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
            if (mTextLocales != null) {
                mPaint.setTextLocales(mTextLocales);
            }
        }
        if (mPaintDirty) {
            mPaint.setTextSize(mTextSize);
            mPaint.setLetterSpacing(mLetterSpacing);
            mPaintDirty = false;
        }
        return mPaint;
    }

    public TextPaint getPaint() {
        return paint();
    }

    /**
     * The current layout, rebuilt for the current width after a text change once the view
     * has been measured (AOSP makes it in onMeasure and remakes it on a text change); null
     * before that. A view measured but never laid out (a GONE child of a FrameLayout that
     * measures all children, as ViewSwitcher does) has one for its measured width.
     */
    public final Layout getLayout() {
        if (mLayoutWidth < 0) {
            if (isLaidOut()) {
                ensureLayout();
            } else if (mMeasured) {
                makeLayout(Math.max(0, getMeasuredWidth() - getCompoundPaddingLeft()
                        - getCompoundPaddingRight()));
            }
        }
        return mLayoutWidth < 0 ? null : mLayout;
    }

    public int getLineHeight() {
        return Math.round(paint().getFontMetricsInt(null) * mSpacingMult + mSpacingAdd);
    }

    public int getLineCount() {
        if (mLayoutWidth < 0) {
            int width = getWidth() - getCompoundPaddingLeft() - getCompoundPaddingRight();
            makeLayout(Math.max(0, width));
        }
        return mLayout.getLineCount();
    }

    /** The widest paragraph of {@code text}, unwrapped. */
    private float desiredWidth(CharSequence text) {
        if (text.length() == 0) {
            return 0;
        }
        if (mSingleLine) {
            text = singleLine(text);
            if (!(text instanceof android.text.Spanned)) {
                return paint().measureText(text, 0, text.length());
            }
        }
        return Layout.getDesiredWidth(text, paint());
    }

    private Layout.Alignment alignment() {
        // AOSP getLayoutAlignment: textAlignment, unless it defers to gravity.
        switch (getTextAlignment()) {
            case TEXT_ALIGNMENT_TEXT_START:
            case TEXT_ALIGNMENT_VIEW_START:
                return Layout.Alignment.ALIGN_NORMAL;
            case TEXT_ALIGNMENT_TEXT_END:
            case TEXT_ALIGNMENT_VIEW_END:
                return Layout.Alignment.ALIGN_OPPOSITE;
            case TEXT_ALIGNMENT_CENTER:
                return Layout.Alignment.ALIGN_CENTER;
            default:
                break;
        }
        int g = Gravity.getAbsoluteGravity(mGravity, getLayoutDirection())
                & Gravity.HORIZONTAL_GRAVITY_MASK;
        boolean rtlView = getLayoutDirection() == LAYOUT_DIRECTION_RTL;
        switch (g) {
            case Gravity.CENTER_HORIZONTAL:
                return Layout.Alignment.ALIGN_CENTER;
            case Gravity.RIGHT:
                return rtlView ? Layout.Alignment.ALIGN_NORMAL : Layout.Alignment.ALIGN_OPPOSITE;
            default:
                return rtlView ? Layout.Alignment.ALIGN_OPPOSITE : Layout.Alignment.ALIGN_NORMAL;
        }
    }

    /** Lays out the displayed text for a content box {@code width} px wide. */
    private void makeLayout(int width) {
        mLayoutWidth = width;
        final CharSequence text = displayText();
        final TextPaint paint = paint();
        final Layout.Alignment align = alignment();
        // A single line scrolls rather than wraps, unless it ellipsizes.
        int wantWidth = width;
        final boolean ellipsize = mEllipsize != null && mEllipsize != TextUtils.TruncateAt.MARQUEE;
        if (mHorizontallyScrolling && !ellipsize) {
            wantWidth = Math.max(width, (int) Math.ceil(desiredWidth(text)));
        }
        mBoring = BoringLayout.isBoring(text, paint, TextDirectionHeuristics.FIRSTSTRONG_LTR,
                mUseFallbackLineSpacing, mBoring);
        if (mBoring != null && (mBoring.width <= wantWidth || ellipsize && mMaxLines == 1)) {
            mLayout = BoringLayout.make(text, paint, wantWidth, align, mSpacingMult,
                    mSpacingAdd, mBoring, mIncludePad, ellipsize ? mEllipsize : null, width);
            return;
        }
        StaticLayout.Builder b = StaticLayout.Builder.obtain(text, 0, text.length(), paint,
                wantWidth)
                .setAlignment(align)
                .setLineSpacing(mSpacingAdd, mSpacingMult)
                .setIncludePad(mIncludePad)
                .setUseLineSpacingFromFallbacks(mUseFallbackLineSpacing)
                .setBreakStrategy(mBreakStrategy)
                .setHyphenationFrequency(mHyphenationFrequency)
                .setJustificationMode(mJustificationMode)
                .setMaxLines(mMaxLines);
        if (ellipsize) {
            b.setEllipsize(mEllipsize).setEllipsizedWidth(width);
        }
        mLayout = b.build();
    }

    /** Height of the layout's first {@code maxLines} lines, at least {@code mMinLines}. */
    private int desiredHeight() {
        final Layout layout = mLayout;
        final int count = layout.getLineCount();
        int h = count > mMaxLines ? layout.getLineTop(mMaxLines) : layout.getHeight();
        if (count < mMinLines) {
            h += getLineHeight() * (mMinLines - count);
        }
        return h;
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        final int widthMode = MeasureSpec.getMode(widthMeasureSpec);
        final int heightMode = MeasureSpec.getMode(heightMeasureSpec);
        final int widthSize = MeasureSpec.getSize(widthMeasureSpec);
        final int heightSize = MeasureSpec.getSize(heightMeasureSpec);
        final int hPad = getCompoundPaddingLeft() + getCompoundPaddingRight();
        final int vPad = getCompoundPaddingTop() + getCompoundPaddingBottom();

        int width;
        if (widthMode == MeasureSpec.EXACTLY) {
            width = widthSize;
        } else {
            float desired = desiredWidth(transformedText());
            if (mHint != null) {
                desired = Math.max(desired, desiredWidth(mHint));
            }
            width = (int) Math.ceil(desired);
            for (int i = 1; i < 4; i += 2) {
                if (mDrawables[i] != null) {
                    width = Math.max(width, mDrawables[i].getBounds().width());
                }
            }
            width += hPad;
            // AOSP: the maximum first, so the minimum wins; ems count line heights.
            width = Math.min(width, mMaxWidthEms ? mMaxWidth * getLineHeight() : mMaxWidth);
            width = Math.max(width, mMinWidthEms ? mMinWidth * getLineHeight() : mMinWidth);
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
            makeLayout(Math.max(0, width - hPad));
            int textHeight = desiredHeight();
            for (int i = 0; i < 4; i += 2) {
                if (mDrawables[i] != null) {
                    textHeight = Math.max(textHeight, mDrawables[i].getBounds().height());
                }
            }
            height = Math.min(Math.max(textHeight + vPad, mMinHeightPx), mMaxHeightPx);
            height = Math.max(height, getSuggestedMinimumHeight());
            if (heightMode == MeasureSpec.AT_MOST) {
                height = Math.min(heightSize, height);
            }
        }
        setMeasuredDimension(width, height);
        mMeasured = true;
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        // Auto-size once the width and height are known.
        autoSizeText();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        if (w - getCompoundPaddingLeft() - getCompoundPaddingRight() != mLayoutWidth) {
            mLayoutWidth = -1;
        }
    }

    /**
     * AOSP's hidden {@code getVerticalOffset}: the text block's offset from the top of the
     * content box per vertical gravity (apps reach it by reflection, e.g. to place a custom
     * cursor). The text and the hint share one layout here, so {@code forceNormal} changes
     * nothing.
     */
    int getVerticalOffset(boolean forceNormal) {
        if (getWidth() <= 0) {
            return 0;
        }
        ensureLayout();
        return mLayout != null ? verticalOffset() : 0;
    }

    /** Offset of the text block from the top of the content box, per vertical gravity. */
    private int verticalOffset() {
        final int box = getHeight() - getCompoundPaddingTop() - getCompoundPaddingBottom();
        final int textHeight = mLayout.getHeight();
        if (textHeight >= box) {
            return 0;
        }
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
        final int width = Math.max(0,
                getWidth() - getCompoundPaddingLeft() - getCompoundPaddingRight());
        if (mLayoutWidth != width) {
            makeLayout(width);
        }
    }

    @Override
    public int getBaseline() {
        ensureLayout();
        return getCompoundPaddingTop() + verticalOffset() + mLayout.getLineBaseline(0);
    }

    @Override
    protected void onDraw(android.graphics.Canvas canvas) {
        drawCompoundDrawables(canvas);
        if (displayText().length() == 0 && !(mText instanceof android.text.Editable && isFocused())) {
            return;
        }
        ensureLayout();
        final TextPaint paint = paint();
        paint.setColor(mText.length() == 0 ? getCurrentHintTextColor() : mCurTextColor);
        paint.drawableState = getDrawableState();
        if (mLinkTextColor != null) {
            paint.linkColor = mLinkTextColor.getColorForState(paint.drawableState, 0);
        }
        final int left = getCompoundPaddingLeft();
        final int top = getCompoundPaddingTop();
        final int saveCount = canvas.save();
        canvas.clipRect(getScrollX() + left, getScrollY() + top,
                getScrollX() + getWidth() - getCompoundPaddingRight(),
                getScrollY() + getHeight() - getCompoundPaddingBottom());
        canvas.translate(left, top + verticalOffset());
        drawHighlights(canvas);
        if (mEditor != null) {
            mEditor.drawHighlight(canvas, mLayout, paint, mHighlightColor);
            paint.setColor(mText.length() == 0 ? getCurrentHintTextColor() : mCurTextColor);
        } else if (mMovement != null && (isFocused() || isPressed())) {
            drawSelection(canvas, paint);
            paint.setColor(mText.length() == 0 ? getCurrentHintTextColor() : mCurTextColor);
        }
        mLayout.draw(canvas);
        if (mEditor != null) {
            mEditor.drawCursor(canvas, mLayout, paint, mCurTextColor);
        }
        canvas.restoreToCount(saveCount);
    }

    /**
     * The selection of non-editable text with a movement method, such as a pressed link (AOSP
     * getUpdatedHighlightPath).
     */
    private void drawSelection(android.graphics.Canvas canvas, TextPaint paint) {
        int start = android.text.Selection.getSelectionStart(mText);
        int end = android.text.Selection.getSelectionEnd(mText);
        if (start < 0 || end < 0 || start == end) {
            return;
        }
        if (start > end) {
            int t = start;
            start = end;
            end = t;
        }
        paint.setColor(mHighlightColor);
        drawRange(canvas, start, end, paint);
    }

    /** Fills the text from {@code start} to {@code end}, line by line, with {@code paint}. */
    private void drawRange(android.graphics.Canvas canvas, int start, int end, Paint paint) {
        final int length = mLayout.getText().length();
        start = Math.max(0, Math.min(start, length));
        end = Math.max(0, Math.min(end, length));
        if (start >= end) {
            return;
        }
        int first = mLayout.getLineForOffset(start);
        int last = mLayout.getLineForOffset(end);
        for (int line = first; line <= last; line++) {
            float left = line == first ? mLayout.getPrimaryHorizontal(start)
                    : mLayout.getLineLeft(line);
            float right = line == last ? mLayout.getPrimaryHorizontal(end)
                    : mLayout.getLineRight(line);
            canvas.drawRect(Math.min(left, right), mLayout.getLineTop(line),
                    Math.max(left, right), mLayout.getLineBottom(line), paint);
        }
    }

    /** AOSP: {@link #setHighlights} ranges, then search results, behind the text. */
    private void drawHighlights(android.graphics.Canvas canvas) {
        if (mText.length() == 0) {
            return;
        }
        if (mHighlights != null) {
            for (int i = 0; i < mHighlights.getSize(); i++) {
                final int[] ranges = mHighlights.getRanges(i);
                for (int j = 0; j + 1 < ranges.length; j += 2) {
                    drawRange(canvas, ranges[j], ranges[j + 1], mHighlights.getPaint(i));
                }
            }
        }
        if (mSearchResultHighlights != null) {
            if (mSearchResultPaint == null) {
                mSearchResultPaint = new Paint();
            }
            final Paint paint = mSearchResultPaint;
            for (int j = 0; j + 1 < mSearchResultHighlights.length; j += 2) {
                paint.setColor(j / 2 == mFocusedSearchResultIndex
                        ? mFocusedSearchResultHighlightColor : mSearchResultHighlightColor);
                drawRange(canvas, mSearchResultHighlights[j], mSearchResultHighlights[j + 1],
                        paint);
            }
        }
    }

    /** Draws the compound drawables around the text box, centered on it (AOSP onDraw). */
    private void drawCompoundDrawables(android.graphics.Canvas canvas) {
        final Drawable[] d = mDrawables;
        if (d[0] == null && d[1] == null && d[2] == null && d[3] == null) {
            return;
        }
        final int compoundTop = getCompoundPaddingTop();
        final int compoundBottom = getCompoundPaddingBottom();
        final int compoundLeft = getCompoundPaddingLeft();
        final int compoundRight = getCompoundPaddingRight();
        final int scrollX = getScrollX();
        final int scrollY = getScrollY();
        final int vspace = getHeight() - compoundBottom - compoundTop;
        final int hspace = getWidth() - compoundRight - compoundLeft;
        for (int i = 0; i < 4; i++) {
            final Drawable dr = d[i];
            if (dr == null) {
                continue;
            }
            final android.graphics.Rect b = dr.getBounds();
            final float x;
            final float y;
            switch (i) {
                case 0 -> {
                    x = scrollX + getPaddingLeft();
                    y = scrollY + compoundTop + (vspace - b.height()) / 2;
                }
                case 1 -> {
                    x = scrollX + compoundLeft + (hspace - b.width()) / 2;
                    y = scrollY + getPaddingTop();
                }
                case 2 -> {
                    x = scrollX + getWidth() - getPaddingRight() - b.width();
                    y = scrollY + compoundTop + (vspace - b.height()) / 2;
                }
                default -> {
                    x = scrollX + compoundLeft + (hspace - b.width()) / 2;
                    y = scrollY + getHeight() - getPaddingBottom() - b.height();
                }
            }
            final int save = canvas.save();
            canvas.translate(x - b.left, y - b.top);
            dr.draw(canvas);
            canvas.restoreToCount(save);
        }
    }

    private int verticalOffsetIfLaidOut() {
        return mLayoutWidth < 0 ? 0 : verticalOffset();
    }

    private Drawable drawable(int resId) {
        return resId == 0 ? null : getContext().getDrawable(resId);
    }

    @Override
    protected boolean verifyDrawable(Drawable who) {
        if (super.verifyDrawable(who)) {
            return true;
        }
        for (Drawable d : mDrawables) {
            if (d == who) {
                return true;
            }
        }
        return false;
    }

    // ---------------------------------------------------------------------------------------
    // Keys, focus and touch (AOSP TextView.doKeyDown, onKeyShortcut, Editor focus handling)

    /** AOSP shouldAdvanceFocusOnTab: Tab moves focus unless this is multi-line text input. */
    private boolean shouldAdvanceFocusOnTab() {
        if (mKeyListener != null && !mSingleLine && (getInputType()
                & android.text.InputType.TYPE_MASK_CLASS) == android.text.InputType.TYPE_CLASS_TEXT) {
            final int variation = getInputType() & (android.text.InputType.TYPE_MASK_FLAGS
                    | android.text.InputType.TYPE_MASK_VARIATION);
            if (variation == android.text.InputType.TYPE_TEXT_FLAG_IME_MULTI_LINE
                    || variation == android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE) {
                return false;
            }
        }
        return true;
    }

    @Override
    public boolean onKeyDown(int keyCode, android.view.KeyEvent event) {
        if (!isEnabled()) {
            return super.onKeyDown(keyCode, event);
        }
        switch (keyCode) {
            case android.view.KeyEvent.KEYCODE_ENTER:
            case android.view.KeyEvent.KEYCODE_NUMPAD_ENTER:
                // One line: Enter does not insert a newline. AOSP: a hardware Enter goes to
                // the editor action listener first, as IME_NULL with the key event.
                if (mSingleLine && event.hasNoModifiers() && mEditorActionListener != null
                        && mEditorActionListener.onEditorAction(this,
                                android.view.inputmethod.EditorInfo.IME_NULL, event)) {
                    return true;
                }
                if (mSingleLine && event.hasNoModifiers()) {
                    return super.onKeyDown(keyCode, event);
                }
                break;
            case android.view.KeyEvent.KEYCODE_TAB:
                if ((event.hasNoModifiers()
                        || event.hasModifiers(android.view.KeyEvent.META_SHIFT_ON))
                        && shouldAdvanceFocusOnTab()) {
                    return super.onKeyDown(keyCode, event);
                }
                break;
            default:
                break;
        }
        if (mKeyListener != null && mText instanceof android.text.Editable e
                && mKeyListener.onKeyDown(this, e, keyCode, event)) {
            return true;
        }
        if (mMovement != null && getLayout() != null && mText instanceof android.text.Spannable sp
                && mMovement.onKeyDown(this, sp, keyCode, event)) {
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override
    public boolean onKeyUp(int keyCode, android.view.KeyEvent event) {
        if (!isEnabled()) {
            return super.onKeyUp(keyCode, event);
        }
        if (mKeyListener != null && mText instanceof android.text.Editable e
                && mKeyListener.onKeyUp(this, e, keyCode, event)) {
            return true;
        }
        if (mMovement != null && getLayout() != null && mText instanceof android.text.Spannable sp
                && mMovement.onKeyUp(this, sp, keyCode, event)) {
            return true;
        }
        return super.onKeyUp(keyCode, event);
    }

    @Override
    public boolean onKeyShortcut(int keyCode, android.view.KeyEvent event) {
        if (event.hasModifiers(android.view.KeyEvent.META_CTRL_ON)) {
            switch (keyCode) {
                case android.view.KeyEvent.KEYCODE_A:
                    return onTextContextMenuItem(android.R.id.selectAll);
                case android.view.KeyEvent.KEYCODE_X:
                    return onTextContextMenuItem(android.R.id.cut);
                case android.view.KeyEvent.KEYCODE_C:
                    return onTextContextMenuItem(android.R.id.copy);
                case android.view.KeyEvent.KEYCODE_V:
                    return onTextContextMenuItem(android.R.id.paste);
                default:
                    break;
            }
        } else if (event.hasModifiers(android.view.KeyEvent.META_CTRL_ON
                | android.view.KeyEvent.META_SHIFT_ON)
                && keyCode == android.view.KeyEvent.KEYCODE_V) {
            return onTextContextMenuItem(android.R.id.pasteAsPlainText);
        }
        return super.onKeyShortcut(keyCode, event);
    }

    @Override
    protected void onFocusChanged(boolean focused, int direction,
            android.graphics.Rect previouslyFocusedRect) {
        super.onFocusChanged(focused, direction, previouslyFocusedRect);
        if (focused && mMovement != null && mText instanceof android.text.Spannable sp) {
            mMovement.onTakeFocus(this, sp, direction);
        }
        // AOSP Editor.onFocusChanged.
        if (focused) {
            if (mSelectAllOnFocus && mText instanceof android.text.Spannable sp) {
                android.text.Selection.setSelection(sp, 0, sp.length());
            }
            mTouchFocusSelected = true;
        }
        if (mEditor != null) {
            if (focused) {
                mEditor.makeBlink();
            } else {
                mEditor.stopBlink();
            }
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasWindowFocus) {
        super.onWindowFocusChanged(hasWindowFocus);
        if (mEditor != null) {
            if (hasWindowFocus) {
                mEditor.makeBlink();
            } else {
                mEditor.stopBlink();
            }
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        if (mEditor != null) {
            mEditor.stopBlink();
        }
    }

    @Override
    public boolean onTouchEvent(android.view.MotionEvent event) {
        if (event.getActionMasked() == android.view.MotionEvent.ACTION_DOWN) {
            // AOSP Editor: set again if this touch gives the view focus.
            mTouchFocusSelected = false;
        }
        final boolean superResult = super.onTouchEvent(event);
        // AOSP: links in selectable (non-editable) text are tapped through the movement
        // method, before the editor's text selection sees the touch.
        if (mEditor != null && !onCheckIsTextEditor()
                && mMovement instanceof android.text.method.LinkMovementMethod && isEnabled()
                && mText instanceof android.text.Spannable sp && getLayout() != null
                && mMovement.onTouchEvent(this, sp, event)) {
            return true;
        }
        if (mEditor != null && mEditor.onTouchEvent(event)) {
            return true;
        }
        if (mEditor != null && event.getActionMasked() == android.view.MotionEvent.ACTION_UP
                && isFocused() && isEnabled()) {
            mEditor.onTap(event.getX(), event.getY());
        }
        // AOSP: the movement method (links, scrolling) sees the touch of non-editable text.
        if (mMovement != null && mEditor == null && isEnabled()
                && mText instanceof android.text.Spannable sp && getLayout() != null
                && mMovement.onTouchEvent(this, sp, event)) {
            return true;
        }
        return superResult;
    }

    public enum BufferType {
        NORMAL, SPANNABLE, EDITABLE;
    }
    public void addTextChangedListener(android.text.TextWatcher p0) {
        if (mListeners == null) {
            mListeners = new java.util.ArrayList<>();
        }
        mListeners.add(p0);
    }
    public void beginBatchEdit() {
        if (++mBatchEditNesting == 1) {
            onBeginBatchEdit();
        }
    }
    public boolean bringPointIntoView(int offset) {
        return bringPointIntoView(offset, false);
    }

    /**
     * Scrolls so the character at {@code offset} is visible with some slack (AOSP's
     * algorithm, without the animated scroll): true if the view scrolled or asked an ancestor
     * to show the point. Before the view is laid out there is nothing to scroll.
     */
    public boolean bringPointIntoView(int offset, boolean requestRectWithoutFocus) {
        if (!isLaidOut()) {
            return false;
        }
        ensureLayout();
        final Layout layout = mLayout;
        offset = Math.max(0, Math.min(offset, layout.getText().length()));
        final int line = layout.getLineForOffset(offset);
        final int grav;
        switch (layout.getParagraphAlignment(line)) {
            case ALIGN_NORMAL:
                grav = layout.getParagraphDirection(line);
                break;
            case ALIGN_OPPOSITE:
                grav = -layout.getParagraphDirection(line);
                break;
            case ALIGN_CENTER:
            default:
                grav = 0;
                break;
        }
        final int x = (int) layout.getPrimaryHorizontal(offset);
        final int top = layout.getLineTop(line);
        final int bottom = layout.getLineTop(line + 1);
        int left = (int) Math.floor(layout.getLineLeft(line));
        int right = (int) Math.ceil(layout.getLineRight(line));
        final int ht = layout.getHeight();
        final int hspace = getWidth() - getCompoundPaddingLeft() - getCompoundPaddingRight();
        final int vspace = getHeight() - getExtendedPaddingTop() - getExtendedPaddingBottom();
        if (!mHorizontallyScrolling && right - left > hspace && right > x) {
            right = Math.max(x, left + hspace);
        }
        int hslack = (bottom - top) / 2;
        int vslack = hslack;
        if (vslack > vspace / 4) {
            vslack = vspace / 4;
        }
        if (hslack > hspace / 4) {
            hslack = hspace / 4;
        }
        int hs = getScrollX();
        int vs = getScrollY();
        if (top - vs < vslack) {
            vs = top - vslack;
        }
        if (bottom - vs > vspace - vslack) {
            vs = bottom - (vspace - vslack);
        }
        if (ht - vs < vspace) {
            vs = ht - vspace;
        }
        if (0 - vs > 0) {
            vs = 0;
        }
        if (grav != 0) {
            if (x - hs < hslack) {
                hs = x - hslack;
            }
            if (x - hs > hspace - hslack) {
                hs = x - (hspace - hslack);
            }
        }
        if (grav < 0) {
            if (left - hs > 0) {
                hs = left;
            }
            if (right - hs < hspace) {
                hs = right - hspace;
            }
        } else if (grav > 0) {
            if (right - hs < hspace) {
                hs = right - hspace;
            }
            if (left - hs > 0) {
                hs = left;
            }
        } else if (right - left <= hspace) {
            hs = left - (hspace - (right - left)) / 2; // the whole line fits: center it
        } else if (x > right - hslack) {
            hs = right - hspace;
        } else if (x < left + hslack) {
            hs = left;
        } else if (left > hs) {
            hs = left;
        } else if (right < hs + hspace) {
            hs = right - hspace;
        } else {
            if (x - hs < hslack) {
                hs = x - hslack;
            }
            if (x - hs > hspace - hslack) {
                hs = x - (hspace - hslack);
            }
        }
        boolean changed = false;
        if (hs != getScrollX() || vs != getScrollY()) {
            scrollTo(hs, vs);
            changed = true;
        }
        if (requestRectWithoutFocus || isFocused()) {
            // The point in content coordinates, as requestRectangleOnScreen takes them.
            final android.graphics.Rect r = new android.graphics.Rect(x - 2, top, x + 2, bottom);
            r.offset(getCompoundPaddingLeft(), getExtendedPaddingTop() + verticalOffset());
            if (requestRectangleOnScreen(r)) {
                changed = true;
            }
        }
        return changed;
    }
    public void clearComposingText() {
        if (mText instanceof android.text.Spannable sp) {
            android.view.inputmethod.BaseInputConnection.removeComposingSpans(sp);
        }
    }
    /** AOSP: logs the frame, scroll, text and layout size at the given indent depth. */
    public void debug(int p0) {
        String output = "  ".repeat(Math.max(0, p0)) + "frame={" + getLeft() + ", " + getTop()
                + ", " + getRight() + ", " + getBottom() + "} scroll={" + getScrollX() + ", "
                + getScrollY() + "} mText=\"" + mText + "\" ";
        if (mLayoutWidth >= 0 && mLayout != null) {
            output += "mLayout width=" + mLayout.getWidth() + " height=" + mLayout.getHeight();
        }
        android.util.Log.d("View", output);
    }
    public boolean didTouchFocusSelect() {
        return mTouchFocusSelected;
    }
    public void endBatchEdit() {
        if (mBatchEditNesting > 0 && --mBatchEditNesting == 0) {
            onEndBatchEdit();
            if (mImeUpdatePending) {
                reportToIme();
            }
        }
    }
    /** All of the text, with the selection (AOSP extracts a window when asked to). */
    public boolean extractText(android.view.inputmethod.ExtractedTextRequest p0, android.view.inputmethod.ExtractedText p1) {
        if (!(mText instanceof android.text.Editable) || p1 == null) {
            return false;
        }
        p1.text = mText.toString();
        p1.startOffset = 0;
        p1.partialStartOffset = -1;
        p1.partialEndOffset = -1;
        p1.selectionStart = getSelectionStart();
        p1.selectionEnd = getSelectionEnd();
        p1.flags = mSingleLine ? android.view.inputmethod.ExtractedText.FLAG_SINGLE_LINE : 0;
        return true;
    }
    public final int getAutoLinkMask() {
        return mAutoLinkMask;
    }
    public int getAutoSizeMaxTextSize() {
        return mAutoSizer.maxTextSize();
    }
    public int getAutoSizeMinTextSize() {
        return mAutoSizer.minTextSize();
    }
    public int getAutoSizeStepGranularity() {
        return mAutoSizer.stepGranularity();
    }
    public int[] getAutoSizeTextAvailableSizes() {
        return mAutoSizer.availableSizes();
    }
    public int getAutoSizeTextType() {
        return mAutoSizer.type();
    }
    public int getBreakStrategy() {
        return mBreakStrategy;
    }
    public int getCompoundDrawablePadding() {
        return mDrawablePadding;
    }
    public android.graphics.BlendMode getCompoundDrawableTintBlendMode() {
        return mDrawableBlendMode;
    }
    public android.content.res.ColorStateList getCompoundDrawableTintList() {
        return mDrawableTintList;
    }
    public android.graphics.PorterDuff.Mode getCompoundDrawableTintMode() {
        return mDrawableBlendMode != null ? Drawable.porterDuff(mDrawableBlendMode) : null;
    }
    public android.graphics.drawable.Drawable[] getCompoundDrawables() {
        return mDrawables.clone();
    }
    public android.graphics.drawable.Drawable[] getCompoundDrawablesRelative() {
        // Left-to-right only: start is left.
        return mDrawables.clone();
    }
    public int getCompoundPaddingBottom() {
        Drawable d = mDrawables[3];
        return getPaddingBottom() + (d == null ? 0 : d.getBounds().height() + mDrawablePadding);
    }
    public int getCompoundPaddingEnd() {
        return getCompoundPaddingRight();
    }
    public int getCompoundPaddingLeft() {
        Drawable d = mDrawables[0];
        return getPaddingLeft() + (d == null ? 0 : d.getBounds().width() + mDrawablePadding);
    }
    public int getCompoundPaddingRight() {
        Drawable d = mDrawables[2];
        return getPaddingRight() + (d == null ? 0 : d.getBounds().width() + mDrawablePadding);
    }
    public int getCompoundPaddingStart() {
        return getCompoundPaddingLeft();
    }
    public int getCompoundPaddingTop() {
        Drawable d = mDrawables[1];
        return getPaddingTop() + (d == null ? 0 : d.getBounds().height() + mDrawablePadding);
    }
    public android.view.ActionMode.Callback getCustomInsertionActionModeCallback() {
        return mCustomInsertionActionModeCallback;
    }
    public android.view.ActionMode.Callback getCustomSelectionActionModeCallback() {
        return mCustomSelectionActionModeCallback;
    }
    protected boolean getDefaultEditable() {
        return false;
    }
    protected android.text.method.MovementMethod getDefaultMovementMethod() {
        return null;
    }
    public android.text.Editable getEditableText() {
        return mText instanceof android.text.Editable e ? e : null;
    }
    public CharSequence getError() {
        return mError;
    }
    /** The compound padding, plus the space below the shown lines when maxLines cuts them. */
    public int getExtendedPaddingBottom() {
        final int[] extra = maxLinesExtraPadding();
        return getCompoundPaddingBottom() + (extra == null ? 0 : extra[1]);
    }
    /** The compound padding, plus the space above the shown lines when maxLines cuts them. */
    public int getExtendedPaddingTop() {
        final int[] extra = maxLinesExtraPadding();
        return getCompoundPaddingTop() + (extra == null ? 0 : extra[0]);
    }

    /**
     * AOSP getExtendedPadding{Top,Bottom}: when more lines than maxLines exist, the space the
     * first maxLines leave in the box, split by vertical gravity as {top, bottom}; else null.
     */
    private int[] maxLinesExtraPadding() {
        if (mMaxLines == Integer.MAX_VALUE) {
            return null;
        }
        ensureLayout();
        if (mLayout.getLineCount() <= mMaxLines) {
            return null;
        }
        final int viewht = getHeight() - getCompoundPaddingTop() - getCompoundPaddingBottom();
        final int space = viewht - mLayout.getLineTop(mMaxLines);
        if (space <= 0) {
            return null;
        }
        switch (mGravity & Gravity.VERTICAL_GRAVITY_MASK) {
            case Gravity.TOP:
                return new int[] {0, space};
            case Gravity.BOTTOM:
                return new int[] {space, 0};
            default:
                return new int[] {space / 2, space - space / 2};
        }
    }
    public android.text.InputFilter[] getFilters() {
        return mFilters;
    }
    public int getFirstBaselineToTopHeight() {
        return getPaddingTop() - paint().getFontMetricsInt().top;
    }
    public int getFocusedSearchResultHighlightColor() {
        return mFocusedSearchResultHighlightColor;
    }
    public int getFocusedSearchResultIndex() {
        return mFocusedSearchResultIndex;
    }
    public String getFontFeatureSettings() {
        return paint().getFontFeatureSettings();
    }
    public String getFontVariationSettings() {
        return paint().getFontVariationSettings();
    }
    public boolean getFreezesText() {
        return mFreezesText;
    }
    public int getHighlightColor() {
        return mHighlightColor;
    }
    public android.text.Highlights getHighlights() {
        return mHighlights;
    }
    public final android.content.res.ColorStateList getHintTextColors() {
        return mHintTextColor;
    }
    public int getHyphenationFrequency() {
        return mHyphenationFrequency;
    }
    public int getImeActionId() {
        return mImeActionId;
    }
    public CharSequence getImeActionLabel() {
        return mImeActionLabel;
    }
    public android.os.LocaleList getImeHintLocales() {
        return mImeHintLocales;
    }
    public int getImeOptions() {
        return mImeOptions;
    }
    /** AOSP: the extras reported in the EditorInfo, created when {@code p0} asks. */
    public android.os.Bundle getInputExtras(boolean p0) {
        if (mInputExtras == null && p0) {
            mInputExtras = new android.os.Bundle();
        }
        return mInputExtras;
    }
    public int getInputType() {
        if (mInputType < 0) {
            mInputType = getDefaultEditable() ? android.text.InputType.TYPE_CLASS_TEXT
                    | (mSingleLine ? 0 : android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE)
                    : android.text.InputType.TYPE_NULL;
        }
        return mInputType;
    }
    public int getJustificationMode() {
        return mJustificationMode;
    }
    public final android.text.method.KeyListener getKeyListener() {
        return mKeyListener;
    }
    public int getLastBaselineToBottomHeight() {
        return getPaddingBottom() + paint().getFontMetricsInt().bottom;
    }
    public float getLetterSpacing() {
        return mLetterSpacing;
    }
    public int getLineBounds(int line, android.graphics.Rect bounds) {
        ensureLayout();
        final int baseline = mLayout.getLineBounds(line, bounds);
        // The text origin, as getBaseline and onDraw place it.
        final int voffset = getCompoundPaddingTop() + verticalOffset();
        if (bounds != null) {
            bounds.offset(getCompoundPaddingLeft(), voffset);
        }
        return baseline + voffset;
    }
    public int getLineBreakStyle() {
        return mLineBreakStyle;
    }
    public int getLineBreakWordStyle() {
        return mLineBreakWordStyle;
    }
    public final android.content.res.ColorStateList getLinkTextColors() {
        return mLinkTextColor;
    }
    public final boolean getLinksClickable() {
        return mLinksClickable;
    }
    /** Stored only: marquee scrolling is not drawn. AOSP's default: three times. */
    private int mMarqueeRepeatLimit = 3;

    public int getMarqueeRepeatLimit() {
        return mMarqueeRepeatLimit;
    }
    public int getMaxEms() {
        return mMaxWidthEms ? mMaxWidth : -1;
    }
    public int getMaxHeight() {
        return mMaxHeightPx;
    }
    public int getMaxWidth() {
        return mMaxWidthEms ? -1 : mMaxWidth;
    }
    public int getMinEms() {
        return mMinWidthEms ? mMinWidth : -1;
    }
    public int getMinHeight() {
        return mMinHeightPx;
    }
    public int getMinWidth() {
        return mMinWidthEms ? -1 : mMinWidth;
    }
    public android.graphics.Paint.FontMetrics getMinimumFontMetrics() {
        return mMinimumFontMetrics;
    }
    public final android.text.method.MovementMethod getMovementMethod() {
        return mMovement;
    }
    public int getOffsetForPosition(float p0, float p1) {
        Layout layout = getLayout();
        if (layout == null) {
            return -1;
        }
        // Empty, the layout shows the hint (displayText), but offsets index the text: AOSP
        // lays the hint out separately and answers 0 here.
        if (mText.length() == 0) {
            return 0;
        }
        float y = Math.max(0, p1 - getTotalPaddingTop()) + getScrollY();
        float x = Math.max(0, p0 - getTotalPaddingLeft()) + getScrollX();
        int line = layout.getLineForVertical((int) y);
        return layout.getOffsetForHorizontal(line, x);
    }
    public int getPaintFlags() {
        return paint().getFlags();
    }
    public String getPrivateImeOptions() {
        return mPrivateImeOptions;
    }
    public int getSearchResultHighlightColor() {
        return mSearchResultHighlightColor;
    }
    public int[] getSearchResultHighlights() {
        return mSearchResultHighlights;
    }
    public int getSelectionEnd() {
        return android.text.Selection.getSelectionEnd(mText);
    }
    public int getSelectionStart() {
        return android.text.Selection.getSelectionStart(mText);
    }
    public int getShadowColor() {
        return mShadowColor;
    }
    public float getShadowDx() {
        return mShadowDx;
    }
    public float getShadowDy() {
        return mShadowDy;
    }
    public float getShadowRadius() {
        return mShadowRadius;
    }
    public boolean getShiftDrawingOffsetForStartOverhang() {
        return mShiftDrawingOffsetForStartOverhang;
    }
    public final boolean getShowSoftInputOnFocus() {
        return mShowSoftInputOnFocus;
    }
    /** The classifier set, else {@code TextClassifier.NO_OP}: there is no classification service. */
    public android.view.textclassifier.TextClassifier getTextClassifier() {
        return mTextClassifier != null ? mTextClassifier
                : android.view.textclassifier.TextClassifier.NO_OP;
    }
    private android.view.ActionMode.Callback mCustomSelectionActionModeCallback;
    private android.view.ActionMode.Callback mCustomInsertionActionModeCallback;
    private String mPrivateImeOptions;
    private android.os.Bundle mInputExtras;
    private android.view.textclassifier.TextClassifier mTextClassifier;
    /** Select handles, loaded from their resources when first asked for (AOSP). */
    private android.graphics.drawable.Drawable mTextSelectHandle;
    private android.graphics.drawable.Drawable mTextSelectHandleLeft;
    private android.graphics.drawable.Drawable mTextSelectHandleRight;
    private int mTextSelectHandleRes;
    private int mTextSelectHandleLeftRes;
    private int mTextSelectHandleRightRes;
    /** {@link #setHighlights} and search results, drawn behind the text (AOSP colors). */
    private android.text.Highlights mHighlights;
    private int[] mSearchResultHighlights;
    private int mFocusedSearchResultIndex = FOCUSED_SEARCH_RESULT_INDEX_NONE;
    private int mSearchResultHighlightColor = 0xFFFFFF00;
    private int mFocusedSearchResultHighlightColor = 0xFFFF9632;
    private Paint mSearchResultPaint;
    /** {@link #setSelectAllOnFocus}; whether focus last came with a touch (AOSP Editor). */
    private boolean mSelectAllOnFocus;
    private boolean mTouchFocusSelected;
    private android.widget.Scroller mScroller;
    /** The cursor drawable; stored only (the cursor is drawn as a line). */
    private android.graphics.drawable.Drawable mCursorDrawable;
    /** Whether the app set the cursor drawable, so the theme's no longer applies. */
    private boolean mCursorDrawableSet;

    /** The app's cursor drawable, else the theme's {@code textCursorDrawable}, loaded once. */
    public android.graphics.drawable.Drawable getTextCursorDrawable() {
        if (mCursorDrawable == null && !mCursorDrawableSet) {
            mCursorDrawableSet = true;
            android.util.TypedValue value = new android.util.TypedValue();
            if (getContext().getTheme().resolveAttribute(android.R.attr.textCursorDrawable,
                    value, true) && value.resourceId != 0) {
                mCursorDrawable = getContext().getDrawable(value.resourceId);
            }
        }
        return mCursorDrawable;
    }
    public android.text.TextDirectionHeuristic getTextDirectionHeuristic() {
        // ponytail: LTR only, like the rest of this TextView; resolve textDirection for RTL.
        return android.text.TextDirectionHeuristics.FIRSTSTRONG_LTR;
    }
    public java.util.Locale getTextLocale() {
        return getTextLocales().get(0);
    }
    public android.os.LocaleList getTextLocales() {
        return mTextLocales != null ? mTextLocales : android.os.LocaleList.getDefault();
    }
    /** AOSP: a copy of the paint with the line breaking, direction and hyphenation. */
    public android.text.PrecomputedText.Params getTextMetricsParams() {
        return new android.text.PrecomputedText.Params.Builder(new TextPaint(paint()))
                .setLineBreakConfig(new android.graphics.text.LineBreakConfig.Builder()
                        .setLineBreakStyle(mLineBreakStyle)
                        .setLineBreakWordStyle(mLineBreakWordStyle).build())
                .setTextDirection(getTextDirectionHeuristic())
                .setBreakStrategy(mBreakStrategy)
                .setHyphenationFrequency(mHyphenationFrequency)
                .build();
    }
    public float getTextScaleX() {
        return paint().getTextScaleX();
    }
    public android.graphics.drawable.Drawable getTextSelectHandle() {
        if (mTextSelectHandle == null && mTextSelectHandleRes != 0) {
            mTextSelectHandle = getContext().getDrawable(mTextSelectHandleRes);
        }
        return mTextSelectHandle;
    }
    public android.graphics.drawable.Drawable getTextSelectHandleLeft() {
        if (mTextSelectHandleLeft == null && mTextSelectHandleLeftRes != 0) {
            mTextSelectHandleLeft = getContext().getDrawable(mTextSelectHandleLeftRes);
        }
        return mTextSelectHandleLeft;
    }
    public android.graphics.drawable.Drawable getTextSelectHandleRight() {
        if (mTextSelectHandleRight == null && mTextSelectHandleRightRes != 0) {
            mTextSelectHandleRight = getContext().getDrawable(mTextSelectHandleRightRes);
        }
        return mTextSelectHandleRight;
    }
    public int getTextSizeUnit() {
        return mTextSizeUnit;
    }
    public int getTotalPaddingBottom() {
        return getCompoundPaddingBottom();
    }
    public int getTotalPaddingEnd() {
        return getTotalPaddingRight();
    }
    public int getTotalPaddingLeft() {
        return getCompoundPaddingLeft();
    }
    public int getTotalPaddingRight() {
        return getCompoundPaddingRight();
    }
    public int getTotalPaddingStart() {
        return getTotalPaddingLeft();
    }
    public int getTotalPaddingTop() {
        return getCompoundPaddingTop() + verticalOffsetIfLaidOut();
    }
    public final android.text.method.TransformationMethod getTransformationMethod() {
        return mTransformation;
    }
    public android.graphics.Typeface getTypeface() {
        return paint().getTypeface();
    }
    public android.text.style.URLSpan[] getUrls() {
        if (mText instanceof android.text.Spanned sp) {
            return sp.getSpans(0, mText.length(), android.text.style.URLSpan.class);
        }
        return new android.text.style.URLSpan[0];
    }
    public boolean getUseBoundsForWidth() {
        return mUseBoundsForWidth;
    }
    public boolean hasSelection() {
        int start = getSelectionStart();
        int end = getSelectionEnd();
        return start >= 0 && end > 0 && start != end;
    }
    public boolean isAllCaps() {
        return mAllCaps;
    }
    public boolean isCursorVisible() {
        return mCursorVisible;
    }
    @SuppressWarnings("deprecation")
    public boolean isElegantTextHeight() {
        return paint().isElegantTextHeight();
    }
    public boolean isFallbackLineSpacing() {
        return mUseFallbackLineSpacing;
    }
    public final boolean isHorizontallyScrollable() {
        return mHorizontallyScrolling;
    }
    /** AOSP: whether the input method is connected to this view. */
    public boolean isInputMethodTarget() {
        return android.view.inputmethod.InputMethodManager.get().isActive(this);
    }
    public boolean isLocalePreferredLineHeightForMinimumUsed() {
        return mLocalePreferredLineHeightForMinimumUsed;
    }
    public boolean isSingleLine() {
        return mSingleLine;
    }
    /** AOSP: editable text of a plain-text variation without the no-suggestions flag. */
    public boolean isSuggestionsEnabled() {
        if (mEditor == null) {
            return false;
        }
        final int type = getInputType();
        if ((type & android.text.InputType.TYPE_MASK_CLASS)
                != android.text.InputType.TYPE_CLASS_TEXT) {
            return false;
        }
        if ((type & android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS) > 0) {
            return false;
        }
        final int variation = type & android.text.InputType.TYPE_MASK_VARIATION;
        return variation == android.text.InputType.TYPE_TEXT_VARIATION_NORMAL
                || variation == android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_SUBJECT
                || variation == android.text.InputType.TYPE_TEXT_VARIATION_LONG_MESSAGE
                || variation == android.text.InputType.TYPE_TEXT_VARIATION_SHORT_MESSAGE
                || variation == android.text.InputType.TYPE_TEXT_VARIATION_WEB_EDIT_TEXT;
    }
    public boolean isTextSelectable() {
        return mEditor != null && mEditor.mTextIsSelectable;
    }
    /** AOSP: moves a collapsed cursor onto the visible part of the text; true if it moved. */
    public boolean moveCursorToVisibleOffset() {
        if (!(mText instanceof android.text.Spannable sp)) {
            return false;
        }
        final int start = getSelectionStart();
        if (start != getSelectionEnd() || getLayout() == null) {
            return false;
        }
        final Layout layout = mLayout;
        int line = layout.getLineForOffset(start);
        final int top = layout.getLineTop(line);
        final int bottom = layout.getLineTop(line + 1);
        final int vspace = getHeight() - getExtendedPaddingTop() - getExtendedPaddingBottom();
        int vslack = (bottom - top) / 2;
        if (vslack > vspace / 4) {
            vslack = vspace / 4;
        }
        final int vs = getScrollY();
        if (top < vs + vslack) {
            line = layout.getLineForVertical(vs + vslack + (bottom - top));
        } else if (bottom > vspace + vs - vslack) {
            line = layout.getLineForVertical(vspace + vs - vslack - (bottom - top));
        }
        final int hspace = getWidth() - getCompoundPaddingLeft() - getCompoundPaddingRight();
        final int hs = getScrollX();
        final int leftChar = layout.getOffsetForHorizontal(line, hs);
        final int rightChar = layout.getOffsetForHorizontal(line, hspace + hs);
        final int newStart = Math.max(Math.min(leftChar, rightChar),
                Math.min(start, Math.max(leftChar, rightChar)));
        if (newStart != start) {
            android.text.Selection.setSelection(sp, newStart);
            return true;
        }
        return false;
    }
    /** Called when the first batch edit opens; does nothing by default. */
    public void onBeginBatchEdit() {
    }
    /** Does nothing by default, as in AOSP (AutoCompleteTextView overrides it). */
    public void onCommitCompletion(android.view.inputmethod.CompletionInfo p0) {
    }
    /** AOSP flashes the corrected range; nothing is drawn for it here. */
    public void onCommitCorrection(android.view.inputmethod.CorrectionInfo p0) {
    }
    /** AOSP: the listener first; else Next/Previous move focus. There is no soft keyboard. */
    public void onEditorAction(int actionCode) {
        if (mEditorActionListener != null
                && mEditorActionListener.onEditorAction(this, actionCode, null)) {
            return;
        }
        final int direction = actionCode == android.view.inputmethod.EditorInfo.IME_ACTION_NEXT
                ? FOCUS_FORWARD
                : actionCode == android.view.inputmethod.EditorInfo.IME_ACTION_PREVIOUS
                        ? FOCUS_BACKWARD : 0;
        if (direction != 0) {
            final android.view.View v = focusSearch(direction);
            if (v != null && !v.requestFocus(direction)) {
                throw new IllegalStateException("focus search returned a view "
                        + "that wasn't able to take focus!");
            }
        }
    }
    /** Called when the last open batch edit closes; does nothing by default. */
    public void onEndBatchEdit() {
    }
    public boolean onPrivateIMECommand(String p0, android.os.Bundle p1) {
        return false;
    }
    public void onRestoreInstanceState(android.os.Parcelable p0) {
        if (!(p0 instanceof SavedState ss)) {
            super.onRestoreInstanceState(p0);
            return;
        }
        super.onRestoreInstanceState(ss.getSuperState());
        if (ss.text != null) {
            setText(ss.text);
        }
        if (ss.selStart >= 0 && ss.selEnd >= 0 && mText instanceof android.text.Spannable sp) {
            int len = mText.length();
            if (ss.selStart <= len && ss.selEnd <= len) {
                android.text.Selection.setSelection(sp, ss.selStart, ss.selEnd);
            }
        }
    }
    /** AOSP: the text when frozen (EditText always is), and the selection when there is one. */
    public android.os.Parcelable onSaveInstanceState() {
        android.os.Parcelable superState = super.onSaveInstanceState();
        final boolean freezesText = getFreezesText();
        final int start = getSelectionStart();
        final int end = getSelectionEnd();
        final boolean hasSelection = start >= 0 || end >= 0;
        if (!freezesText && !hasSelection) {
            return superState;
        }
        SavedState ss = new SavedState(superState);
        if (freezesText) {
            ss.text = mText.toString();
        }
        if (hasSelection) {
            ss.selStart = start;
            ss.selEnd = end;
        }
        ss.frozenWithFocus = isFocused() && start >= 0 && end >= 0;
        return ss;
    }
    /** AOSP: tells assistive technologies; subclasses override it to follow the selection. */
    protected void onSelectionChanged(int p0, int p1) {
        sendAccessibilityEvent(
                android.view.accessibility.AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED);
    }
    /** Called after the text changed and the text watchers heard of it; empty by default. */
    protected void onTextChanged(CharSequence p0, int p1, int p2, int p3) {
    }
    public boolean onTextContextMenuItem(int p0) {
        return mEditor != null && mEditor.onTextContextMenuItem(p0);
    }
    public void removeTextChangedListener(android.text.TextWatcher p0) {
        if (mListeners != null) {
            mListeners.remove(p0);
        }
    }
    public void setAllCaps(boolean p0) {
        // AOSP AllCapsTransformationMethod: upper case in the view's locale.
        if (p0) {
            setTransformationMethod(new android.text.method.TransformationMethod() {
                @Override
                public CharSequence getTransformation(CharSequence source, android.view.View view) {
                    if (source == null) {
                        return null;
                    }
                    java.util.Locale locale = getTextLocale();
                    return source.toString().toUpperCase(
                            locale != null ? locale : java.util.Locale.getDefault());
                }

                @Override
                public void onFocusChanged(android.view.View view, CharSequence sourceText,
                        boolean focused, int direction, android.graphics.Rect previouslyFocusedRect) {
                }
            });
            mAllCaps = true;
        } else {
            setTransformationMethod(null);
        }
    }
    /** Applies on the next {@link #setText}, as in AOSP. */
    public final void setAutoLinkMask(int mask) {
        mAutoLinkMask = mask;
    }
    public void setAutoSizeTextTypeUniformWithConfiguration(int p0, int p1, int p2, int p3) {
        if (mAutoSizer.setUniformWithConfiguration(p0, p1, p2, p3,
                getResources().getDisplayMetrics())) {
            autoSizeText();
        }
    }
    public void setAutoSizeTextTypeUniformWithPresetSizes(int[] p0, int p1) {
        if (mAutoSizer.setUniformWithPresetSizes(p0, p1, getResources().getDisplayMetrics())) {
            autoSizeText();
        }
    }
    public void setAutoSizeTextTypeWithDefaults(int p0) {
        if (mAutoSizer.setTypeWithDefaults(p0, getResources().getDisplayMetrics())) {
            autoSizeText();
        }
    }

    // ---- Auto-size (TextViewAutoSizer) ----

    /** AOSP {@code supportsAutoSizeText}: editable text (EditText) does not auto-size. */
    boolean isAutoSizeSupported() {
        return !getDefaultEditable();
    }

    /** Applies the largest auto-size text size that fits the measured content box. */
    private void autoSizeText() {
        final boolean ellipsize = mEllipsize != null
                && mEllipsize != TextUtils.TruncateAt.MARQUEE;
        int availableWidth = 0;
        int availableHeight = 0;
        if (getMeasuredWidth() > 0 && getMeasuredHeight() > 0) {
            availableWidth = mHorizontallyScrolling && !ellipsize ? VERY_WIDE
                    : getMeasuredWidth() - getCompoundPaddingLeft() - getCompoundPaddingRight();
            availableHeight = getMeasuredHeight() - getCompoundPaddingTop()
                    - getCompoundPaddingBottom();
        }
        final float optimal = mAutoSizer.autoSize(availableWidth, availableHeight);
        if (optimal > 0 && optimal != mTextSize) {
            mTextSize = optimal;
            mTextSizeUnit = TypedValue.COMPLEX_UNIT_PX;
            mPaintDirty = true;
            mLayoutWidth = -1; // Laid out again when drawn or queried.
            invalidate();
        }
    }

    /**
     * Whether the text at {@code sizePx} fits in lines and height. The probe layout is not
     * capped at maxLines (ours stops breaking there, AOSP's keeps counting), so the line check
     * sees an overflow.
     */
    boolean textFitsAt(TextPaint probe, int sizePx, int width, int height) {
        final CharSequence text = transformedText();
        probe.setTextSize(sizePx);
        final StaticLayout layout = StaticLayout.Builder.obtain(text, 0, text.length(), probe,
                width)
                .setAlignment(alignment())
                .setLineSpacing(mSpacingAdd, mSpacingMult)
                .setIncludePad(mIncludePad)
                .setUseLineSpacingFromFallbacks(mUseFallbackLineSpacing)
                .setBreakStrategy(mBreakStrategy)
                .setHyphenationFrequency(mHyphenationFrequency)
                .build();
        return layout.getLineCount() <= mMaxLines && layout.getHeight() <= height;
    }
    public void setBreakStrategy(int p0) {
        if (mBreakStrategy != p0) {
            mBreakStrategy = p0;
            textChanged();
        }
    }
    public void setCompoundDrawablePadding(int p0) {
        if (mDrawablePadding != p0) {
            mDrawablePadding = p0;
            textChanged();
        }
    }
    public void setCompoundDrawableTintBlendMode(android.graphics.BlendMode blendMode) {
        mDrawableBlendMode = blendMode;
        mHasDrawableTintMode = true;
        applyCompoundDrawableTint();
        invalidate();
    }
    public void setCompoundDrawableTintList(android.content.res.ColorStateList tint) {
        mDrawableTintList = tint;
        mHasDrawableTint = true;
        applyCompoundDrawableTint();
        invalidate();
    }
    public void setCompoundDrawableTintMode(android.graphics.PorterDuff.Mode tintMode) {
        setCompoundDrawableTintBlendMode(tintMode != null ? Drawable.blendOf(tintMode) : null);
    }
    public void setCompoundDrawables(android.graphics.drawable.Drawable p0, android.graphics.drawable.Drawable p1, android.graphics.drawable.Drawable p2, android.graphics.drawable.Drawable p3) {
        Drawable[] next = {p0, p1, p2, p3};
        for (int i = 0; i < 4; i++) {
            Drawable old = mDrawables[i];
            if (old != null && old != next[i]) {
                old.setCallback(null);
            }
            if (next[i] != null) {
                next[i].setCallback(this);
                if (next[i].isStateful()) {
                    next[i].setState(getDrawableState());
                }
            }
            mDrawables[i] = next[i];
        }
        applyCompoundDrawableTint();
        textChanged();
    }

    /** Applies the compound drawable tint to every compound drawable (AOSP). */
    private void applyCompoundDrawableTint() {
        if (!mHasDrawableTint && !mHasDrawableTintMode) {
            return;
        }
        final int[] state = getDrawableState();
        for (Drawable dr : mDrawables) {
            if (dr == null) {
                continue;
            }
            dr.mutate();
            if (mHasDrawableTint) {
                dr.setTintList(mDrawableTintList);
            }
            if (mHasDrawableTintMode) {
                dr.setTintBlendMode(mDrawableBlendMode);
            }
            // The drawable (or one of its children) may not have been stateful before the
            // tint, so set the state again.
            if (dr.isStateful()) {
                dr.setState(state);
            }
        }
    }
    public void setCompoundDrawablesRelative(android.graphics.drawable.Drawable p0, android.graphics.drawable.Drawable p1, android.graphics.drawable.Drawable p2, android.graphics.drawable.Drawable p3) {
        setCompoundDrawables(p0, p1, p2, p3);
    }
    public void setCompoundDrawablesRelativeWithIntrinsicBounds(int p0, int p1, int p2, int p3) {
        setCompoundDrawablesWithIntrinsicBounds(p0, p1, p2, p3);
    }
    public void setCompoundDrawablesRelativeWithIntrinsicBounds(android.graphics.drawable.Drawable p0, android.graphics.drawable.Drawable p1, android.graphics.drawable.Drawable p2, android.graphics.drawable.Drawable p3) {
        setCompoundDrawablesWithIntrinsicBounds(p0, p1, p2, p3);
    }
    public void setCompoundDrawablesWithIntrinsicBounds(int p0, int p1, int p2, int p3) {
        setCompoundDrawablesWithIntrinsicBounds(drawable(p0), drawable(p1), drawable(p2),
                drawable(p3));
    }
    public void setCompoundDrawablesWithIntrinsicBounds(android.graphics.drawable.Drawable p0, android.graphics.drawable.Drawable p1, android.graphics.drawable.Drawable p2, android.graphics.drawable.Drawable p3) {
        for (Drawable d : new Drawable[] {p0, p1, p2, p3}) {
            if (d != null) {
                d.setBounds(0, 0, d.getIntrinsicWidth(), d.getIntrinsicHeight());
            }
        }
        setCompoundDrawables(p0, p1, p2, p3);
    }
    public void setCursorVisible(boolean p0) {
        if (mCursorVisible != p0) {
            mCursorVisible = p0;
            invalidate();
        }
    }
    /** Stored only: there is no text action mode (floating toolbar) to customize. */
    public void setCustomInsertionActionModeCallback(android.view.ActionMode.Callback p0) {
        mCustomInsertionActionModeCallback = p0;
    }
    /** Stored only: there is no text action mode (floating toolbar) to customize. */
    public void setCustomSelectionActionModeCallback(android.view.ActionMode.Callback p0) {
        mCustomSelectionActionModeCallback = p0;
    }
    public final void setEditableFactory(android.text.Editable.Factory p0) {
        mEditableFactory = p0;
        setText(mText);
    }
    @SuppressWarnings("deprecation")
    public void setElegantTextHeight(boolean p0) {
        if (p0 != paint().isElegantTextHeight()) {
            mPaint.setElegantTextHeight(p0);
            textChanged();
        }
    }
    public void setEms(int p0) {
        mMinWidth = mMaxWidth = p0;
        mMinWidthEms = mMaxWidthEms = true;
        requestLayout();
        invalidate();
    }
    /** {@link #setError(CharSequence, Drawable)} with the framework's error icon. */
    public void setError(CharSequence p0) {
        if (p0 == null) {
            setError(null, null);
            return;
        }
        final Drawable icon = getContext().getDrawable(
                droiduin.view.PrivateRes.id("drawable", "indicator_input_error"));
        if (icon != null) {
            icon.setBounds(0, 0, icon.getIntrinsicWidth(), icon.getIntrinsicHeight());
        }
        setError(p0, icon);
    }
    /**
     * Shows {@code icon} in place of the right compound drawable, as AOSP does, and the message
     * as the view's tooltip (shown on hover, the desktop's way) instead of AOSP's popup below
     * the focused field. Null clears both, restoring the drawable and tooltip it replaced.
     */
    public void setError(CharSequence p0, android.graphics.drawable.Drawable p1) {
        final CharSequence error = TextUtils.stringOrSpannedString(p0);
        if (error != null && mError == null) {
            mErrorReplacedDrawable = mDrawables[2];
            mErrorReplacedTooltip = getTooltipText();
        }
        final Drawable right = error != null ? p1 : mErrorReplacedDrawable;
        final CharSequence tooltip = error != null ? error : mErrorReplacedTooltip;
        if (error == null) {
            mErrorReplacedDrawable = null;
            mErrorReplacedTooltip = null;
        }
        mError = error;
        setCompoundDrawables(mDrawables[0], mDrawables[1], right, mDrawables[3]);
        setTooltipText(tooltip);
    }
    /** AOSP: an input method's edit of the extracted text, then its selection. */
    public void setExtractedText(android.view.inputmethod.ExtractedText p0) {
        final android.text.Editable content = getEditableText();
        if (p0.text != null) {
            if (content == null) {
                setText(p0.text, BufferType.EDITABLE);
            } else {
                int start = 0;
                int end = content.length();
                if (p0.partialStartOffset >= 0) {
                    start = Math.min(p0.partialStartOffset, end);
                    end = Math.min(p0.partialEndOffset, end);
                }
                if (TextUtils.equals(content.subSequence(start, end), p0.text)) {
                    if (p0.text instanceof android.text.Spanned spanned) {
                        TextUtils.copySpansFrom(spanned, 0, end - start, Object.class, content,
                                start);
                    }
                } else {
                    content.replace(start, end, p0.text);
                }
            }
        }
        if (mText instanceof android.text.Spannable sp) {
            final int n = sp.length();
            android.text.Selection.setSelection(sp,
                    Math.max(0, Math.min(p0.selectionStart, n)),
                    Math.max(0, Math.min(p0.selectionEnd, n)));
            if ((p0.flags & android.view.inputmethod.ExtractedText.FLAG_SELECTING) != 0) {
                android.text.method.MetaKeyKeyListener.startSelecting(this, sp);
            } else {
                android.text.method.MetaKeyKeyListener.stopSelecting(this, sp);
            }
        }
        if (p0.hint != null || mHint != null) {
            setHint(p0.hint);
        }
    }
    public void setFallbackLineSpacing(boolean p0) {
        if (mUseFallbackLineSpacing != p0) {
            mUseFallbackLineSpacing = p0;
            textChanged();
        }
    }
    public void setFilters(android.text.InputFilter[] p0) {
        if (p0 == null) {
            throw new IllegalArgumentException();
        }
        mFilters = p0;
        if (mText instanceof android.text.Editable e) {
            e.setFilters(p0);
        }
    }
    /** AOSP: the top padding that puts the first baseline {@code p0} px below the top. */
    public void setFirstBaselineToTopHeight(int p0) {
        if (p0 < 0) {
            throw new IllegalArgumentException("value must not be negative");
        }
        final Paint.FontMetricsInt fm = paint().getFontMetricsInt();
        final int fontMetricsTop = mIncludePad ? fm.top : fm.ascent;
        if (p0 > Math.abs(fontMetricsTop)) {
            setPadding(getPaddingLeft(), p0 + fontMetricsTop, getPaddingRight(),
                    getPaddingBottom());
        }
    }
    public void setFocusedSearchResultHighlightColor(int p0) {
        mFocusedSearchResultHighlightColor = p0;
    }
    public void setFocusedSearchResultIndex(int p0) {
        if (mSearchResultHighlights == null) {
            throw new IllegalArgumentException("Search result range must be set beforehand.");
        }
        if (p0 < -1 || p0 >= mSearchResultHighlights.length / 2) {
            throw new IllegalArgumentException("Focused index(" + p0 + ") must be larger than "
                    + "-1 and less than range count(" + (mSearchResultHighlights.length / 2)
                    + ")");
        }
        mFocusedSearchResultIndex = p0;
        invalidate();
    }
    public void setFontFeatureSettings(String p0) {
        // As AOSP: straight on the paint, then a new layout.
        TextPaint paint = paint();
        if (!java.util.Objects.equals(p0, paint.getFontFeatureSettings())) {
            paint.setFontFeatureSettings(p0);
            textChanged();
        }
    }
    public boolean setFontVariationSettings(String p0) {
        TextPaint paint = paint();
        final String old = paint.getFontVariationSettings();
        if (java.util.Objects.equals(p0, old)) {
            return true;
        }
        final boolean valid = paint.setFontVariationSettings(p0);
        if (valid && !java.util.Objects.equals(old, paint.getFontVariationSettings())) {
            textChanged();
        }
        return valid;
    }
    protected boolean setFrame(int p0, int p1, int p2, int p3) {
        throw new droiduin.NotImplemented("android.widget.TextView#setFrame(int,int,int,int)");
    }
    public void setFreezesText(boolean p0) {
        mFreezesText = p0;
    }
    public void setHeight(int p0) {
        mMinHeightPx = mMaxHeightPx = p0;
        requestLayout();
        invalidate();
    }
    public void setHighlightColor(int p0) {
        if (mHighlightColor != p0) {
            mHighlightColor = p0;
            invalidate();
        }
    }
    public void setHighlights(android.text.Highlights p0) {
        mHighlights = p0;
        invalidate();
    }
    public void setHorizontallyScrolling(boolean whether) {
        if (mHorizontallyScrolling != whether) {
            mHorizontallyScrolling = whether;
            textChanged();
        }
    }
    public void setHyphenationFrequency(int p0) {
        if (mHyphenationFrequency != p0) {
            mHyphenationFrequency = p0;
            textChanged();
        }
    }
    public void setImeActionLabel(CharSequence label, int actionId) {
        mImeActionLabel = label;
        mImeActionId = actionId;
    }
    public void setImeHintLocales(android.os.LocaleList p0) {
        mImeHintLocales = p0;
    }
    public void setImeOptions(int p0) {
        mImeOptions = p0;
    }
    /** AOSP: the extras from an {@code <input-extras>} XML resource. */
    public void setInputExtras(int p0) throws java.io.IOException, org.xmlpull.v1.XmlPullParserException {
        final android.content.res.XmlResourceParser parser = getResources().getXml(p0);
        mInputExtras = new android.os.Bundle();
        getResources().parseBundleExtras(parser, mInputExtras);
    }
    /**
     * AOSP setInputType: also picks the key listener of the input class. Every class has one,
     * {@code TYPE_NULL} too (AOSP's plain {@code TextKeyListener}): apps pass bare flags such
     * as {@code TYPE_TEXT_FLAG_CAP_SENTENCES} and still take hardware keys.
     */
    public void setInputType(int p0) {
        mInputType = p0;
        final int cls = p0 & android.text.InputType.TYPE_MASK_CLASS;
        android.text.method.KeyListener input;
        if (cls == android.text.InputType.TYPE_CLASS_NUMBER) {
            input = android.text.method.DigitsKeyListener.getInstance(getTextLocale(),
                    (p0 & android.text.InputType.TYPE_NUMBER_FLAG_SIGNED) != 0,
                    (p0 & android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL) != 0);
        } else if (cls != android.text.InputType.TYPE_CLASS_TEXT
                && cls != android.text.InputType.TYPE_CLASS_PHONE
                && cls != android.text.InputType.TYPE_CLASS_DATETIME) {
            input = android.text.method.TextKeyListener.getInstance();
        } else {
            // ponytail: phone and date/time classes get the text listener until
            // DialerKeyListener and DateTimeKeyListener are ported.
            boolean autoText = (p0 & android.text.InputType.TYPE_TEXT_FLAG_AUTO_CORRECT) != 0;
            android.text.method.TextKeyListener.Capitalize cap;
            if ((p0 & android.text.InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS) != 0) {
                cap = android.text.method.TextKeyListener.Capitalize.CHARACTERS;
            } else if ((p0 & android.text.InputType.TYPE_TEXT_FLAG_CAP_WORDS) != 0) {
                cap = android.text.method.TextKeyListener.Capitalize.WORDS;
            } else if ((p0 & android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES) != 0) {
                cap = android.text.method.TextKeyListener.Capitalize.SENTENCES;
            } else {
                cap = android.text.method.TextKeyListener.Capitalize.NONE;
            }
            input = android.text.method.TextKeyListener.getInstance(autoText, cap);
        }
        mKeyListener = input;
        if (input != null && !(mText instanceof android.text.Editable)) {
            setText(mText);
        }
        // AOSP: a hidden password variation shows dots; leaving it shows the text again.
        final int variation = p0 & (android.text.InputType.TYPE_MASK_CLASS
                | android.text.InputType.TYPE_MASK_VARIATION);
        final android.text.method.PasswordTransformationMethod dots =
                android.text.method.PasswordTransformationMethod.getInstance();
        if (variation == (android.text.InputType.TYPE_CLASS_TEXT
                        | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD)
                || variation == (android.text.InputType.TYPE_CLASS_TEXT
                        | android.text.InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD)
                || variation == (android.text.InputType.TYPE_CLASS_NUMBER
                        | android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD)) {
            setTransformationMethod(dots);
        } else if (mTransformation == dots) {
            setTransformationMethod(null);
        }
    }
    /** Reaches the StaticLayout, which reports the mode but does not stretch lines yet. */
    public void setJustificationMode(int p0) {
        mJustificationMode = p0;
        textChanged();
    }
    public void setKeyListener(android.text.method.KeyListener p0) {
        mKeyListener = p0;
        if (p0 != null) {
            mInputType = p0.getInputType();
            if (!(mText instanceof android.text.Editable)) {
                setText(mText);
            }
            if (mMovement == null) {
                mMovement = getDefaultMovementMethod();
            }
            setFocusable(true);
            setFocusableInTouchMode(true);
            setClickable(true);
        }
    }
    /** AOSP: the bottom padding that puts the last baseline {@code p0} px above the bottom. */
    public void setLastBaselineToBottomHeight(int p0) {
        if (p0 < 0) {
            throw new IllegalArgumentException("value must not be negative");
        }
        final Paint.FontMetricsInt fm = paint().getFontMetricsInt();
        final int fontMetricsBottom = mIncludePad ? fm.bottom : fm.descent;
        if (p0 > Math.abs(fontMetricsBottom)) {
            setPadding(getPaddingLeft(), getPaddingTop(), getPaddingRight(),
                    p0 - fontMetricsBottom);
        }
    }
    public void setLetterSpacing(float p0) {
        if (p0 != mLetterSpacing) {
            mLetterSpacing = p0;
            mPaintDirty = true;
            textChanged();
        }
    }
    public void setLineBreakStyle(int p0) {
        mLineBreakStyle = p0;
    }
    public void setLineBreakWordStyle(int p0) {
        mLineBreakWordStyle = p0;
    }
    public void setLineHeight(int p0) {
        setLineHeightPx(p0);
    }
    /** Non-linear font scaling is not modeled: the height converts with the display metrics. */
    public void setLineHeight(int p0, float p1) {
        setLineHeightPx(TypedValue.applyDimension(p0, p1, getResources().getDisplayMetrics()));
    }
    /** AOSP: the line height becomes line spacing extra over the font height. */
    private void setLineHeightPx(float lineHeight) {
        if (lineHeight < 0) {
            throw new IllegalArgumentException(
                    "Expecting non-negative lineHeight while the input is " + lineHeight);
        }
        final int fontHeight = paint().getFontMetricsInt(null);
        if (lineHeight != fontHeight) {
            setLineSpacing(lineHeight - fontHeight, 1f);
        }
    }
    public final void setLinkTextColor(int color) {
        setLinkTextColor(ColorStateList.valueOf(color));
    }
    public final void setLinkTextColor(android.content.res.ColorStateList colors) {
        mLinkTextColor = colors;
        invalidate();
    }
    /** Whether autoLink installs LinkMovementMethod; applies on the next {@link #setText}. */
    public final void setLinksClickable(boolean whether) {
        mLinksClickable = whether;
    }
    // ponytail: Android 15 line-layout options, stored only: line breaking, the minimum line
    // height (locale-preferred or given font metrics), bounds-based width and start-overhang
    // offsets don't change our layout yet.
    private int mLineBreakStyle;
    private int mLineBreakWordStyle;
    private boolean mLocalePreferredLineHeightForMinimumUsed = true;
    private android.graphics.Paint.FontMetrics mMinimumFontMetrics;
    private boolean mShiftDrawingOffsetForStartOverhang;
    private boolean mUseBoundsForWidth;
    public void setLocalePreferredLineHeightForMinimumUsed(boolean p0) {
        mLocalePreferredLineHeightForMinimumUsed = p0;
    }
    public void setMarqueeRepeatLimit(int p0) {
        mMarqueeRepeatLimit = p0;
    }
    public void setMaxEms(int p0) {
        mMaxWidth = p0;
        mMaxWidthEms = true;
        requestLayout();
        invalidate();
    }
    public void setMaxHeight(int p0) {
        mMaxHeightPx = p0;
        requestLayout();
        invalidate();
    }
    public void setMaxWidth(int p0) {
        mMaxWidth = p0;
        mMaxWidthEms = false;
        requestLayout();
        invalidate();
    }
    public void setMinEms(int p0) {
        mMinWidth = p0;
        mMinWidthEms = true;
        requestLayout();
        invalidate();
    }
    public void setMinHeight(int p0) {
        mMinHeightPx = p0;
        requestLayout();
        invalidate();
    }
    public void setMinWidth(int p0) {
        mMinWidth = p0;
        mMinWidthEms = false;
        requestLayout();
        invalidate();
    }
    public void setMinimumFontMetrics(android.graphics.Paint.FontMetrics p0) {
        mMinimumFontMetrics = p0;
    }
    public final void setMovementMethod(android.text.method.MovementMethod p0) {
        if (mMovement != p0) {
            mMovement = p0;
            if (p0 != null && !(mText instanceof android.text.Spannable)) {
                setText(mText);
            }
            if (p0 != null && mText instanceof android.text.Spannable sp) {
                p0.initialize(this, sp);
            }
            if (p0 != null) {
                setFocusable(true);
                setClickable(true);
                setLongClickable(true);
            }
        }
    }
    public void setOnEditorActionListener(android.widget.TextView.OnEditorActionListener p0) {
        mEditorActionListener = p0;
    }
    public void setPaintFlags(int p0) {
        if (paint().getFlags() != p0) {
            mPaint.setFlags(p0);
            textChanged();
        }
    }
    /** Reported to the input method in {@link android.view.inputmethod.EditorInfo}. */
    public void setPrivateImeOptions(String p0) {
        mPrivateImeOptions = p0;
    }
    public void setRawInputType(int p0) {
        mInputType = p0;
    }
    /** AOSP: a scroller that {@link #computeScroll} follows. */
    public void setScroller(android.widget.Scroller p0) {
        mScroller = p0;
    }

    @Override
    public void computeScroll() {
        if (mScroller != null && mScroller.computeScrollOffset()) {
            scrollTo(mScroller.getCurrX(), mScroller.getCurrY());
            postInvalidate();
        }
    }
    public void setSearchResultHighlightColor(int p0) {
        mSearchResultHighlightColor = p0;
    }
    /** Flattened {start, end, ...} ranges drawn behind the text; the focused one stands out. */
    public void setSearchResultHighlights(int... p0) {
        if (p0 == null) {
            mSearchResultHighlights = null;
            return;
        }
        if (p0.length % 2 == 1) {
            throw new IllegalArgumentException("Flatten ranges must have even numbered elements");
        }
        for (int j = 0; j < p0.length / 2; ++j) {
            if (p0[j * 2] > p0[j * 2 + 1]) {
                throw new IllegalArgumentException("Reverse range found in the flatten range: "
                        + p0[j * 2] + ", " + p0[j * 2 + 1] + " at " + j + "-th range");
            }
        }
        mSearchResultHighlights = p0;
        mFocusedSearchResultIndex = FOCUSED_SEARCH_RESULT_INDEX_NONE;
        invalidate();
    }
    /** AOSP: the whole text is selected when the view gains focus. */
    public void setSelectAllOnFocus(boolean p0) {
        mSelectAllOnFocus = p0;
        if (p0 && !(mText instanceof android.text.Spannable)) {
            setText(mText, BufferType.SPANNABLE);
        }
    }
    public void setShadowLayer(float p0, float p1, float p2, int p3) {
        mShadowRadius = p0;
        mShadowDx = p1;
        mShadowDy = p2;
        mShadowColor = p3;
        paint().setShadowLayer(p0, p1, p2, p3);
        invalidate();
    }
    public void setShiftDrawingOffsetForStartOverhang(boolean p0) {
        mShiftDrawingOffsetForStartOverhang = p0;
    }
    public final void setShowSoftInputOnFocus(boolean p0) {
        // There is no soft input method; stored for the getter.
        mShowSoftInputOnFocus = p0;
    }
    public final void setSpannableFactory(android.text.Spannable.Factory p0) {
        mSpannableFactory = p0;
        setText(mText);
    }
    public void setTextAppearance(int p0) {
        setTextAppearance(getContext(), p0);
    }
    @Deprecated public void setTextAppearance(android.content.Context p0, int p1) {
        // Size, colors and letter spacing, as the constructor reads them from
        // android:textAppearance.
        final float oldSize = mTextSize;
        final float oldSpacing = mLetterSpacing;
        TypedArray appearance = p0.obtainStyledAttributes(p1, APPEARANCE_ATTRS);
        readTextAppearance(appearance, 0, 1, 2, 3, 4);
        appearance.recycle();
        updateTextColors();
        if (mTextSize != oldSize || mLetterSpacing != oldSpacing) {
            mPaintDirty = true;
            textChanged();
        }
    }
    public void setTextClassifier(android.view.textclassifier.TextClassifier p0) {
        mTextClassifier = p0;
    }
    public void setTextCursorDrawable(android.graphics.drawable.Drawable p0) {
        mCursorDrawable = p0;
        mCursorDrawableSet = true;
    }
    public void setTextCursorDrawable(int p0) {
        setTextCursorDrawable(p0 != 0 ? getContext().getDrawable(p0) : null);
    }
    /** AOSP: selectable text is focusable and uses arrow-key movement over spannable text. */
    public void setTextIsSelectable(boolean selectable) {
        if (!selectable && mEditor == null) {
            return;
        }
        if (mEditor == null) {
            mEditor = new Editor(this);
        }
        if (mEditor.mTextIsSelectable == selectable) {
            return;
        }
        mEditor.mTextIsSelectable = selectable;
        setFocusableInTouchMode(selectable);
        setFocusable(selectable);
        setClickable(selectable);
        setLongClickable(selectable);
        setMovementMethod(selectable ? android.text.method.ArrowKeyMovementMethod.getInstance()
                : null);
        setText(mText, selectable ? BufferType.SPANNABLE : BufferType.NORMAL);
    }
    public final void setTextKeepState(CharSequence p0) {
        setTextKeepState(p0, BufferType.NORMAL);
    }
    /** AOSP: sets the text and keeps the selection, clamped to the new length. */
    public final void setTextKeepState(CharSequence p0, android.widget.TextView.BufferType p1) {
        final int start = getSelectionStart();
        final int end = getSelectionEnd();
        final int len = p0.length();
        setText(p0, p1);
        if ((start >= 0 || end >= 0) && mText instanceof android.text.Spannable sp) {
            android.text.Selection.setSelection(sp, Math.max(0, Math.min(start, len)),
                    Math.max(0, Math.min(end, len)));
        }
    }
    public void setTextLocale(java.util.Locale p0) {
        if (p0 == null) {
            throw new IllegalArgumentException("locale cannot be null");
        }
        setTextLocales(new android.os.LocaleList(p0));
    }
    /** As AOSP: on the paint (it measures and shapes with them), then a new layout. */
    public void setTextLocales(android.os.LocaleList p0) {
        if (p0 == null || p0.isEmpty()) {
            throw new IllegalArgumentException("locales cannot be null or empty");
        }
        mTextLocales = p0;
        if (mPaint != null) {
            mPaint.setTextLocales(p0);
        }
        textChanged();
    }
    /**
     * AOSP: the paint, break strategy, hyphenation and line breaking styles from the params.
     * The text direction is not kept: this TextView lays text out left to right.
     */
    public void setTextMetricsParams(android.text.PrecomputedText.Params p0) {
        final TextPaint paint = paint();
        paint.set(p0.getTextPaint());
        mTextSize = paint.getTextSize();
        mLetterSpacing = paint.getLetterSpacing();
        mTextLocales = paint.getTextLocales();
        mBreakStrategy = p0.getBreakStrategy();
        mHyphenationFrequency = p0.getHyphenationFrequency();
        final android.graphics.text.LineBreakConfig config = p0.getLineBreakConfig();
        mLineBreakStyle = Math.max(config.getLineBreakStyle(),
                android.graphics.text.LineBreakConfig.LINE_BREAK_STYLE_NONE);
        mLineBreakWordStyle = Math.max(config.getLineBreakWordStyle(),
                android.graphics.text.LineBreakConfig.LINE_BREAK_WORD_STYLE_NONE);
        textChanged();
    }
    public void setTextScaleX(float p0) {
        if (p0 != paint().getTextScaleX()) {
            mPaint.setTextScaleX(p0);
            textChanged();
        }
    }
    /** Stored only: selection handles are not drawn. */
    public void setTextSelectHandle(android.graphics.drawable.Drawable p0) {
        mTextSelectHandle = java.util.Objects.requireNonNull(p0,
                "The text select handle should not be null.");
        mTextSelectHandleRes = 0;
    }
    public void setTextSelectHandle(int p0) {
        if (p0 == 0) {
            throw new IllegalArgumentException(
                    "The text select handle should be a valid drawable resource id.");
        }
        setTextSelectHandle(getContext().getDrawable(p0));
    }
    /** Stored only: selection handles are not drawn. */
    public void setTextSelectHandleLeft(android.graphics.drawable.Drawable p0) {
        mTextSelectHandleLeft = java.util.Objects.requireNonNull(p0,
                "The text select handle should not be null.");
        mTextSelectHandleLeftRes = 0;
    }
    public void setTextSelectHandleLeft(int p0) {
        if (p0 == 0) {
            throw new IllegalArgumentException(
                    "The text select handle should be a valid drawable resource id.");
        }
        setTextSelectHandleLeft(getContext().getDrawable(p0));
    }
    /** Stored only: selection handles are not drawn. */
    public void setTextSelectHandleRight(android.graphics.drawable.Drawable p0) {
        mTextSelectHandleRight = java.util.Objects.requireNonNull(p0,
                "The text select handle should not be null.");
        mTextSelectHandleRightRes = 0;
    }
    public void setTextSelectHandleRight(int p0) {
        if (p0 == 0) {
            throw new IllegalArgumentException(
                    "The text select handle should be a valid drawable resource id.");
        }
        setTextSelectHandleRight(getContext().getDrawable(p0));
    }
    public final void setTransformationMethod(android.text.method.TransformationMethod p0) {
        if (p0 == mTransformation) {
            return;
        }
        mTransformation = p0;
        mAllCaps = false;
        textChanged();
    }
    public void setTypeface(android.graphics.Typeface p0, int p1) {
        // AOSP: pick the styled family, then fake what it lacks.
        if (p1 > 0) {
            Typeface tf = p0 == null ? Typeface.defaultFromStyle(p1) : Typeface.create(p0, p1);
            setTypeface(tf);
            int need = p1 & ~(tf != null ? tf.getStyle() : 0);
            paint().setFakeBoldText((need & Typeface.BOLD) != 0);
            paint().setTextSkewX((need & Typeface.ITALIC) != 0 ? -0.25f : 0);
        } else {
            paint().setFakeBoldText(false);
            paint().setTextSkewX(0);
            setTypeface(p0);
        }
    }
    public void setTypeface(android.graphics.Typeface p0) {
        if (paint().getTypeface() != p0) {
            paint().setTypeface(p0);
            textChanged();
        }
    }
    public void setUseBoundsForWidth(boolean p0) {
        mUseBoundsForWidth = p0;
    }
    public void setWidth(int p0) {
        mMinWidth = mMaxWidth = p0;
        mMinWidthEms = mMaxWidthEms = false;
        requestLayout();
        invalidate();
    }
    public static interface OnEditorActionListener {
        public boolean onEditorAction(android.widget.TextView p0, int p1, android.view.KeyEvent p2);
    }
    /** TextView state (AOSP layout): selection, frozen text, focus; errors are not kept. */
    public static class SavedState extends android.view.View.BaseSavedState {
        int selStart = -1;
        int selEnd = -1;
        CharSequence text;
        boolean frozenWithFocus;

        SavedState(android.os.Parcelable superState) {
            super(superState);
        }

        private SavedState(android.os.Parcel in, ClassLoader loader) {
            super(in, loader);
            selStart = in.readInt();
            selEnd = in.readInt();
            frozenWithFocus = in.readInt() != 0;
            text = TextUtils.CHAR_SEQUENCE_CREATOR.createFromParcel(in);
            if (in.readInt() != 0) {
                TextUtils.CHAR_SEQUENCE_CREATOR.createFromParcel(in); // error, not shown
            }
        }

        @Override
        public void writeToParcel(android.os.Parcel out, int flags) {
            super.writeToParcel(out, flags);
            out.writeInt(selStart);
            out.writeInt(selEnd);
            out.writeInt(frozenWithFocus ? 1 : 0);
            TextUtils.writeToParcel(text, out, flags);
            out.writeInt(0);
        }

        @Override
        public String toString() {
            String str = "TextView.SavedState{"
                    + Integer.toHexString(System.identityHashCode(this))
                    + " start=" + selStart + " end=" + selEnd;
            if (text != null) {
                str += " text=" + text;
            }
            return str + "}";
        }

        public static final android.os.Parcelable.Creator<android.widget.TextView.SavedState> CREATOR =
                new android.os.Parcelable.ClassLoaderCreator<SavedState>() {
                    @Override
                    public SavedState createFromParcel(android.os.Parcel in) {
                        return new SavedState(in, null);
                    }

                    @Override
                    public SavedState createFromParcel(android.os.Parcel in, ClassLoader l) {
                        return new SavedState(in, l);
                    }

                    @Override
                    public SavedState[] newArray(int size) {
                        return new SavedState[size];
                    }
                };
    }

    /**
     * AOSP: under a mouse, the hand over a clickable span (links), the I-beam over selectable
     * or editable text.
     */
    @Override
    public android.view.PointerIcon onResolvePointerIcon(android.view.MotionEvent event,
            int pointerIndex) {
        if (event.isFromSource(android.view.InputDevice.SOURCE_MOUSE)) {
            final CharSequence text = getText();
            if (text instanceof android.text.Spanned spanned && getLinksClickable()) {
                final int offset = getOffsetForPosition(event.getX(pointerIndex),
                        event.getY(pointerIndex));
                if (spanned.getSpans(offset, offset,
                        android.text.style.ClickableSpan.class).length > 0) {
                    return android.view.PointerIcon.getSystemIcon(getContext(),
                            android.view.PointerIcon.TYPE_HAND);
                }
            }
            if (isTextSelectable()
                    || (text instanceof android.text.Editable && onCheckIsTextEditor()
                            && isEnabled())) {
                return android.view.PointerIcon.getSystemIcon(getContext(),
                        android.view.PointerIcon.TYPE_TEXT);
            }
        }
        return super.onResolvePointerIcon(event, pointerIndex);
    }
}
