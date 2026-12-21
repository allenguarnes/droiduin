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

// Derived from AOSP frameworks/base/core/java/android/widget/TextView.java @ android-15.0.0_r36 (text appearance attributes and their reading and applying, typeface from attributes, the layout core: makeNewLayout, makeSingleLayout, onMeasure, getDesiredHeight, checkForRelayout, hint layout, layout alignment, text direction, vertical offsets, baseline, onDraw's clip and offsets; bringPointIntoView, extended paddings, ems widths, baseline heights, search results, moveCursorToVisibleOffset, setExtractedText, isSuggestionsEnabled; the editor hooks: onTouchEvent, performLongClick, the context menu, isFromPrimePointer, showUIForTouchScreen, the selection and clipboard capability checks, isPositionVisible and the coordinate helpers; the Enter handling of doKeyDown/onKeyUp, shouldAdvanceFocusOnEnter, getActionIdForEnterEvent, setInputType's single-line rule)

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
 * Displays text. Text appearances (style &lt; textAppearance &lt; the view's own attributes),
 * typefaces from fontFamily, typeface, textStyle and textFontWeight, and the layout core
 * (text and hint layouts, measuring, maxLines and maxHeight as exclusive modes, extended
 * padding, vertical offsets, baseline, drawing clip) follow AOSP's TextView. Text is laid out
 * by {@link BoringLayout} (one line that fits), {@link StaticLayout}, or for spannable text
 * {@link android.text.DynamicLayout}. Links: a movement method (LinkMovementMethod) gets
 * touches, {@code autoLink} runs {@link android.text.util.Linkify}, and spans use the
 * {@code textColorLink} color.
 *
 * <p>Unlike AOSP, horizontally scrolling text is laid out as wide as its widest line rather
 * than {@code VERY_WIDE} and scrolled into place, which places it the same way.
 */
public class TextView extends android.view.View implements android.view.ViewTreeObserver.OnPreDrawListener {
    public static final int AUTO_SIZE_TEXT_TYPE_NONE = 0;
    public static final int AUTO_SIZE_TEXT_TYPE_UNIFORM = 1;
    public static final int FOCUSED_SEARCH_RESULT_INDEX_NONE = -1;
    private static final int DEFAULT_TEXT_SIZE_PX = 15;

    /**
     * AOSP {@code R.styleable.TextAppearance}: what a text appearance style sets. The TextView
     * array starts with the same attributes, so its first {@link #AP_COUNT} indices are
     * appearance indices too (AOSP {@code sAppearanceValues}).
     */
    private static final int[] APPEARANCE_ATTRS = {
        android.R.attr.textColorHighlight,
        android.R.attr.searchResultHighlightColor,
        android.R.attr.focusedSearchResultHighlightColor,
        android.R.attr.textColor,
        android.R.attr.textColorHint,
        android.R.attr.textColorLink,
        android.R.attr.textSize,
        android.R.attr.textLocale,
        android.R.attr.typeface,
        android.R.attr.fontFamily,
        android.R.attr.textStyle,
        android.R.attr.textFontWeight,
        android.R.attr.textAllCaps,
        android.R.attr.shadowColor,
        android.R.attr.shadowDx,
        android.R.attr.shadowDy,
        android.R.attr.shadowRadius,
        android.R.attr.elegantTextHeight,
        android.R.attr.fallbackLineSpacing,
        android.R.attr.letterSpacing,
        android.R.attr.fontFeatureSettings,
        android.R.attr.fontVariationSettings,
        android.R.attr.lineBreakStyle,
        android.R.attr.lineBreakWordStyle,
    };
    private static final int AP_TEXT_COLOR_HIGHLIGHT = 0;
    private static final int AP_SEARCH_RESULT_HIGHLIGHT_COLOR = 1;
    private static final int AP_FOCUSED_SEARCH_RESULT_HIGHLIGHT_COLOR = 2;
    private static final int AP_TEXT_COLOR = 3;
    private static final int AP_TEXT_COLOR_HINT = 4;
    private static final int AP_TEXT_COLOR_LINK = 5;
    private static final int AP_TEXT_SIZE = 6;
    private static final int AP_TEXT_LOCALE = 7;
    private static final int AP_TYPEFACE = 8;
    private static final int AP_FONT_FAMILY = 9;
    private static final int AP_TEXT_STYLE = 10;
    private static final int AP_TEXT_FONT_WEIGHT = 11;
    private static final int AP_TEXT_ALL_CAPS = 12;
    private static final int AP_SHADOW_COLOR = 13;
    private static final int AP_SHADOW_DX = 14;
    private static final int AP_SHADOW_DY = 15;
    private static final int AP_SHADOW_RADIUS = 16;
    private static final int AP_ELEGANT_TEXT_HEIGHT = 17;
    private static final int AP_FALLBACK_LINE_SPACING = 18;
    private static final int AP_LETTER_SPACING = 19;
    private static final int AP_FONT_FEATURE_SETTINGS = 20;
    private static final int AP_FONT_VARIATION_SETTINGS = 21;
    private static final int AP_LINE_BREAK_STYLE = 22;
    private static final int AP_LINE_BREAK_WORD_STYLE = 23;
    private static final int AP_COUNT = 24;
    private static final int[] TEXT_VIEW_ATTRS;
    static {
        final int[] own = {
            android.R.attr.textAppearance,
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
            android.R.attr.autoLink,
            android.R.attr.linksClickable,
            android.R.attr.textIsSelectable,
            android.R.attr.autoSizeTextType,
            android.R.attr.autoSizeStepGranularity,
            android.R.attr.autoSizeMinTextSize,
            android.R.attr.autoSizeMaxTextSize,
            android.R.attr.autoSizePresetSizes,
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
            android.R.attr.privateImeOptions,
            android.R.attr.textSelectHandle,
            android.R.attr.textSelectHandleLeft,
            android.R.attr.textSelectHandleRight,
            android.R.attr.breakStrategy,
            android.R.attr.hyphenationFrequency,
            android.R.attr.textCursorDrawable,
            android.R.attr.scrollHorizontally,
            android.R.attr.useBoundsForWidth,
            android.R.attr.cursorVisible,
            android.R.attr.digits,
        };
        TEXT_VIEW_ATTRS = java.util.Arrays.copyOf(APPEARANCE_ATTRS, AP_COUNT + own.length);
        System.arraycopy(own, 0, TEXT_VIEW_ATTRS, AP_COUNT, own.length);
    }
    private static final int A_TEXT_APPEARANCE = AP_COUNT + 0;
    private static final int A_TEXT = AP_COUNT + 1;
    private static final int A_HINT = AP_COUNT + 2;
    private static final int A_GRAVITY = AP_COUNT + 3;
    private static final int A_MAX_LINES = AP_COUNT + 4;
    private static final int A_MIN_LINES = AP_COUNT + 5;
    private static final int A_LINES = AP_COUNT + 6;
    private static final int A_SINGLE_LINE = AP_COUNT + 7;
    private static final int A_ELLIPSIZE = AP_COUNT + 8;
    private static final int A_LINE_SPACING_EXTRA = AP_COUNT + 9;
    private static final int A_LINE_SPACING_MULTIPLIER = AP_COUNT + 10;
    private static final int A_INCLUDE_FONT_PADDING = AP_COUNT + 11;
    private static final int A_FREEZES_TEXT = AP_COUNT + 12;
    private static final int A_INPUT_TYPE = AP_COUNT + 13;
    private static final int A_DRAWABLE_TOP = AP_COUNT + 14;
    private static final int A_DRAWABLE_BOTTOM = AP_COUNT + 15;
    private static final int A_DRAWABLE_LEFT = AP_COUNT + 16;
    private static final int A_DRAWABLE_RIGHT = AP_COUNT + 17;
    private static final int A_DRAWABLE_PADDING = AP_COUNT + 18;
    private static final int A_DRAWABLE_START = AP_COUNT + 19;
    private static final int A_DRAWABLE_END = AP_COUNT + 20;
    private static final int A_DRAWABLE_TINT = AP_COUNT + 21;
    private static final int A_DRAWABLE_TINT_MODE = AP_COUNT + 22;
    private static final int A_MAX_LENGTH = AP_COUNT + 23;
    private static final int A_AUTO_LINK = AP_COUNT + 24;
    private static final int A_LINKS_CLICKABLE = AP_COUNT + 25;
    private static final int A_TEXT_IS_SELECTABLE = AP_COUNT + 26;
    private static final int A_AUTO_SIZE_TEXT_TYPE = AP_COUNT + 27;
    private static final int A_AUTO_SIZE_STEP_GRANULARITY = AP_COUNT + 28;
    private static final int A_AUTO_SIZE_MIN_TEXT_SIZE = AP_COUNT + 29;
    private static final int A_AUTO_SIZE_MAX_TEXT_SIZE = AP_COUNT + 30;
    private static final int A_AUTO_SIZE_PRESET_SIZES = AP_COUNT + 31;
    private static final int A_LINE_HEIGHT = AP_COUNT + 32;
    private static final int A_IME_OPTIONS = AP_COUNT + 33;
    private static final int A_IME_ACTION_LABEL = AP_COUNT + 34;
    private static final int A_IME_ACTION_ID = AP_COUNT + 35;
    private static final int A_EMS = AP_COUNT + 36;
    private static final int A_MIN_EMS = AP_COUNT + 37;
    private static final int A_MAX_EMS = AP_COUNT + 38;
    private static final int A_WIDTH = AP_COUNT + 39;
    private static final int A_MIN_WIDTH = AP_COUNT + 40;
    private static final int A_MAX_WIDTH = AP_COUNT + 41;
    private static final int A_HEIGHT = AP_COUNT + 42;
    private static final int A_MIN_HEIGHT = AP_COUNT + 43;
    private static final int A_MAX_HEIGHT = AP_COUNT + 44;
    private static final int A_FIRST_BASELINE_TO_TOP_HEIGHT = AP_COUNT + 45;
    private static final int A_LAST_BASELINE_TO_BOTTOM_HEIGHT = AP_COUNT + 46;
    private static final int A_JUSTIFICATION_MODE = AP_COUNT + 47;
    private static final int A_TEXT_SCALE_X = AP_COUNT + 48;
    private static final int A_PRIVATE_IME_OPTIONS = AP_COUNT + 49;
    private static final int A_TEXT_SELECT_HANDLE = AP_COUNT + 50;
    private static final int A_TEXT_SELECT_HANDLE_LEFT = AP_COUNT + 51;
    private static final int A_TEXT_SELECT_HANDLE_RIGHT = AP_COUNT + 52;
    private static final int A_BREAK_STRATEGY = AP_COUNT + 53;
    private static final int A_HYPHENATION_FREQUENCY = AP_COUNT + 54;
    private static final int A_TEXT_CURSOR_DRAWABLE = AP_COUNT + 55;
    private static final int A_SCROLL_HORIZONTALLY = AP_COUNT + 56;
    private static final int A_USE_BOUNDS_FOR_WIDTH = AP_COUNT + 57;
    private static final int A_CURSOR_VISIBLE = AP_COUNT + 58;
    private static final int A_DIGITS = AP_COUNT + 59;
    /** Content width of a horizontally scrolling line when auto-sizing (AOSP). */
    static final int VERY_WIDE = 1024 * 1024;
    private static final android.text.InputFilter[] NO_FILTERS = new android.text.InputFilter[0];
    private static final android.text.Spanned EMPTY_SPANNED = new android.text.SpannedString("");
    private static final int DEFAULT_HIGHLIGHT_COLOR = 0x6633B5E5;

    private CharSequence mText = "";
    private android.text.InputFilter[] mFilters = NO_FILTERS;
    /** AOSP: the text is the app's (layout or resource), not typed (autofill sensitivity). */
    private boolean mTextSetFromXmlOrResourceId;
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
    /** The listener took an Enter press, so it hears the release too (AOSP enterDown). */
    private boolean mEnterDown;
    /** Width bounds, in pixels or in ems (line heights) per mode (AOSP). */
    private int mMinWidth;
    private int mMaxWidth = Integer.MAX_VALUE;
    private int mMinWidthMode = PIXELS;
    private int mMaxWidthMode = PIXELS;
    /** Height bounds: lines or pixels per mode, one mode at a time (AOSP). */
    private int mMaximum = Integer.MAX_VALUE;
    private int mMaxMode = LINES;
    private int mMinimum = 0;
    private int mMinMode = LINES;
    /** The maximum the current layout was made for. */
    private int mOldMaximum = mMaximum;
    private int mOldMaxMode = mMaxMode;
    /** The desired height at the last measure that was not EXACTLY; else -1. */
    private int mDesiredHeightAtMeasure = -1;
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
    private boolean mSingleLine;
    private float mShadowRadius, mShadowDx, mShadowDy;
    private int mShadowColor;
    /** Lines are laid out unwrapped and scroll sideways (single line; setHorizontallyScrolling). */
    private boolean mHorizontallyScrolling;
    private TextUtils.TruncateAt mEllipsize;
    /** {@code android:ellipsize="marquee"}: shown ellipsized while not scrolling (AOSP). */
    private boolean mMarqueeShowsEllipsis;
    private float mSpacingMult = 1.0f;
    private float mSpacingAdd;
    /** Paint letter spacing in ems. */
    private float mLetterSpacing;
    private int mBreakStrategy;
    private int mHyphenationFrequency = Layout.HYPHENATION_FREQUENCY_NONE;
    private int mJustificationMode = Layout.JUSTIFICATION_MODE_NONE;
    private boolean mIncludePad = true;
    /** FALLBACK_LINE_SPACING_*: per target SDK as AOSP; line heights cover fallback fonts. */
    private int mUseFallbackLineSpacing;

    private final TextViewAutoSizer mAutoSizer = new TextViewAutoSizer(this);

    private TextPaint mPaint;
    private boolean mPaintDirty = true;

    /** The text and hint layouts; null until measured or drawn, or after a change. */
    private Layout mLayout;
    private Layout mHintLayout;
    /** The content (ellipsis) width the layouts were made for; -1 without layouts. */
    private int mLayoutWidth = -1;
    private android.text.TextDirectionHeuristic mTextDir;
    /** The {@link #setError} message, and what its icon and tooltip replaced. */
    private CharSequence mError;
    private Drawable mErrorReplacedDrawable;
    private CharSequence mErrorReplacedTooltip;
    private BoringLayout.Metrics mBoring;
    private BoringLayout.Metrics mHintBoring;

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
        // No application info: the platform's own views, which get current behavior.
        final int targetSdkVersion = app != null ? app.targetSdkVersion
                : android.os.Build.VERSION_CODES.VANILLA_ICE_CREAM;
        // AOSP compat changes BORINGLAYOUT_FALLBACK_LINESPACING (T) and
        // STATICLAYOUT_FALLBACK_LINESPACING (P).
        if (targetSdkVersion >= android.os.Build.VERSION_CODES.TIRAMISU) {
            mUseFallbackLineSpacing = FALLBACK_LINE_SPACING_ALL;
        } else if (targetSdkVersion >= android.os.Build.VERSION_CODES.P) {
            mUseFallbackLineSpacing = FALLBACK_LINE_SPACING_STATIC_LAYOUT_ONLY;
        } else {
            mUseFallbackLineSpacing = FALLBACK_LINE_SPACING_NONE;
        }
        boolean hasUseBoundForWidthValue = false;

        final TextAppearanceAttributes attributes = new TextAppearanceAttributes();
        attributes.mTextColor = ColorStateList.valueOf(0xFF000000);
        attributes.mTextSize = 15;
        mBreakStrategy = Layout.BREAK_STRATEGY_SIMPLE;
        mHyphenationFrequency = Layout.HYPHENATION_FREQUENCY_NONE;
        mJustificationMode = Layout.JUSTIFICATION_MODE_NONE;

        final android.content.res.Resources.Theme theme = context.getTheme();
        TypedArray a = theme.obtainStyledAttributes(attrs, TEXT_VIEW_ATTRS, defStyleAttr,
                defStyleRes);
        // The text appearance first; the style's and the view's own attributes override it.
        final int ap = a.getResourceId(A_TEXT_APPEARANCE, 0);
        if (ap != 0) {
            TypedArray appearance = theme.obtainStyledAttributes(ap, APPEARANCE_ATTRS);
            readTextAppearance(context, appearance, attributes, false /* styleArray */);
            attributes.mFontFamilyExplicit = false;
            appearance.recycle();
        }
        readTextAppearance(context, a, attributes, true /* styleArray */);

        CharSequence text = "";
        CharSequence hint = null;
        Drawable left = null, top = null, right = null, bottom = null, start = null, end = null;
        int inputType = -1;
        CharSequence digits = null;
        int ellipsize = ELLIPSIZE_NOT_SET;
        boolean singleLine = false;
        int maxlength = -1;
        float lineHeight = -1f;
        int lineHeightUnit = -1;
        int firstBaselineToTopHeight = -1;
        int lastBaselineToBottomHeight = -1;
        boolean selectable = false;
        int autoSizeType = AUTO_SIZE_TEXT_TYPE_NONE;
        float autoSizeMinTextSizeInPx = TextViewAutoSizer.UNSET;
        float autoSizeMaxTextSizeInPx = TextViewAutoSizer.UNSET;
        float autoSizeStepGranularityInPx = TextViewAutoSizer.UNSET;
        TypedArray autoSizePresets = null;
        // In attribute id order, as AOSP's sorted styleable: of two conflicting attributes
        // (maxLines and maxHeight, ems and width, ...) the later one wins.
        for (int attr : TEXT_VIEW_ORDER) {
            if (!a.hasValueOrEmpty(attr)) {
                continue;
            }
            switch (attr) {
                case A_TEXT:
                    text = a.getText(attr);
                    break;
                case A_HINT:
                    hint = a.getText(attr);
                    break;
                case A_GRAVITY:
                    setGravity(a.getInt(attr, -1));
                    break;
                case A_MAX_LINES:
                    setMaxLines(a.getInt(attr, -1));
                    break;
                case A_MAX_HEIGHT:
                    setMaxHeight(a.getDimensionPixelSize(attr, -1));
                    break;
                case A_LINES:
                    setLines(a.getInt(attr, -1));
                    break;
                case A_HEIGHT:
                    setHeight(a.getDimensionPixelSize(attr, -1));
                    break;
                case A_MIN_LINES:
                    setMinLines(a.getInt(attr, -1));
                    break;
                case A_MIN_HEIGHT:
                    setMinHeight(a.getDimensionPixelSize(attr, -1));
                    break;
                case A_MAX_EMS:
                    setMaxEms(a.getInt(attr, -1));
                    break;
                case A_MAX_WIDTH:
                    setMaxWidth(a.getDimensionPixelSize(attr, -1));
                    break;
                case A_EMS:
                    setEms(a.getInt(attr, -1));
                    break;
                case A_WIDTH:
                    setWidth(a.getDimensionPixelSize(attr, -1));
                    break;
                case A_MIN_EMS:
                    setMinEms(a.getInt(attr, -1));
                    break;
                case A_MIN_WIDTH:
                    setMinWidth(a.getDimensionPixelSize(attr, -1));
                    break;
                case A_SCROLL_HORIZONTALLY:
                    if (a.getBoolean(attr, false)) {
                        setHorizontallyScrolling(true);
                    }
                    break;
                case A_SINGLE_LINE:
                    singleLine = a.getBoolean(attr, singleLine);
                    break;
                case A_ELLIPSIZE:
                    ellipsize = a.getInt(attr, ellipsize);
                    break;
                case A_INCLUDE_FONT_PADDING:
                    if (!a.getBoolean(attr, true)) {
                        setIncludeFontPadding(false);
                    }
                    break;
                case A_CURSOR_VISIBLE:
                    if (!a.getBoolean(attr, true)) {
                        mCursorVisible = false;
                    }
                    break;
                case A_LINE_SPACING_EXTRA:
                    mSpacingAdd = a.getDimensionPixelSize(attr, (int) mSpacingAdd);
                    break;
                case A_LINE_SPACING_MULTIPLIER:
                    mSpacingMult = a.getFloat(attr, mSpacingMult);
                    break;
                case A_LINE_HEIGHT: {
                    TypedValue peekValue = a.peekValue(attr);
                    if (peekValue != null && peekValue.type == TypedValue.TYPE_DIMENSION) {
                        lineHeightUnit = peekValue.getComplexUnit();
                        lineHeight = TypedValue.complexToFloat(peekValue.data);
                    } else {
                        lineHeight = a.getDimensionPixelSize(attr, -1);
                    }
                    break;
                }
                case A_FREEZES_TEXT:
                    mFreezesText = a.getBoolean(attr, false);
                    break;
                case A_INPUT_TYPE:
                    inputType = a.getInt(attr, android.text.InputType.TYPE_NULL);
                    break;
                case A_DIGITS:
                    digits = a.getText(attr);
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
                    maxlength = a.getInt(attr, -1);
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
                case A_FIRST_BASELINE_TO_TOP_HEIGHT:
                    firstBaselineToTopHeight = a.getDimensionPixelSize(attr, -1);
                    break;
                case A_LAST_BASELINE_TO_BOTTOM_HEIGHT:
                    lastBaselineToBottomHeight = a.getDimensionPixelSize(attr, -1);
                    break;
                case A_JUSTIFICATION_MODE:
                    mJustificationMode = a.getInt(attr, Layout.JUSTIFICATION_MODE_NONE);
                    break;
                case A_BREAK_STRATEGY:
                    mBreakStrategy = a.getInt(attr, Layout.BREAK_STRATEGY_SIMPLE);
                    break;
                case A_HYPHENATION_FREQUENCY:
                    mHyphenationFrequency = a.getInt(attr, Layout.HYPHENATION_FREQUENCY_NONE);
                    break;
                case A_USE_BOUNDS_FOR_WIDTH:
                    mUseBoundsForWidth = a.getBoolean(attr, false);
                    hasUseBoundForWidthValue = true;
                    break;
                case A_TEXT_CURSOR_DRAWABLE:
                    mCursorDrawableRes = a.getResourceId(attr, 0);
                    break;
                case A_TEXT_SCALE_X:
                    setTextScaleX(a.getFloat(attr, 1.0f));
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
        if (!hasUseBoundForWidthValue) {
            // AOSP compat change USE_BOUNDS_FOR_WIDTH (V).
            mUseBoundsForWidth =
                    targetSdkVersion >= android.os.Build.VERSION_CODES.VANILLA_ICE_CREAM;
        }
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
        // AOSP: an input type makes the TextView editable and overrides singleLine (one line
        // unless a multi-line text class); with android:digits the input type only reaches the
        // IME and singleLine stays as set.
        if (inputType > 0 && digits == null) {
            singleLine = (inputType & (android.text.InputType.TYPE_MASK_CLASS
                    | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE))
                    != (android.text.InputType.TYPE_CLASS_TEXT
                    | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        }
        if (singleLine) {
            applySingleLine(true);
        }
        if (singleLine && inputType <= 0 && !getDefaultEditable()
                && ellipsize == ELLIPSIZE_NOT_SET) {
            ellipsize = ELLIPSIZE_END;
        }
        switch (ellipsize) {
            case ELLIPSIZE_START:
                mEllipsize = TextUtils.TruncateAt.START;
                break;
            case ELLIPSIZE_MIDDLE:
                mEllipsize = TextUtils.TruncateAt.MIDDLE;
                break;
            case ELLIPSIZE_END:
                mEllipsize = TextUtils.TruncateAt.END;
                break;
            case ELLIPSIZE_MARQUEE:
                // AOSP: without fading marquees (config_ui_enableFadingMarquee is false on
                // phones), an idle marquee shows an ellipsis.
                mMarqueeShowsEllipsis = true;
                mEllipsize = TextUtils.TruncateAt.MARQUEE;
                break;
            default:
                break;
        }
        final int variation = inputType > 0 ? inputType & (android.text.InputType.TYPE_MASK_CLASS
                | android.text.InputType.TYPE_MASK_VARIATION) : 0;
        if (variation == (android.text.InputType.TYPE_CLASS_TEXT
                        | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD)
                || variation == (android.text.InputType.TYPE_CLASS_TEXT
                        | android.text.InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD)
                || variation == (android.text.InputType.TYPE_CLASS_NUMBER
                        | android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD)) {
            // AOSP: password text is monospace (isMonospaceEnforced).
            attributes.mTypefaceIndex = MONOSPACE;
        }
        applyTextAppearance(attributes);
        mAutoSizer.configureFromXml(autoSizeType, autoSizeMinTextSizeInPx,
                autoSizeMaxTextSizeInPx, autoSizeStepGranularityInPx, autoSizePresets,
                getResources().getDisplayMetrics());
        if (autoSizePresets != null) {
            autoSizePresets.recycle();
        }
        if (maxlength >= 0) {
            mFilters = new android.text.InputFilter[] {
                new android.text.InputFilter.LengthFilter(maxlength)
            };
        }
        if (digits != null) {
            // AOSP: the digits listener; the input type (text if none) goes to the IME only.
            mKeyListener = android.text.method.DigitsKeyListener.getInstance(digits.toString());
            mInputType = inputType > 0 ? inputType : android.text.InputType.TYPE_CLASS_TEXT;
        } else if (inputType > 0) {
            setInputType(inputType);
        } else if (getDefaultEditable()) {
            mKeyListener = android.text.method.TextKeyListener.getInstance();
        }
        if (getDefaultEditable() || mKeyListener != null) {
            mMovement = getDefaultMovementMethod();
        }
        setText(text);
        // AOSP: text from the layout is the app's, not the user's (not sensitive for autofill).
        mTextSetFromXmlOrResourceId = text != null;
        if (hint != null) {
            mHint = TextUtils.stringOrSpannedString(hint);
        }
        if (selectable) {
            setTextIsSelectable(true);
        }
        // AOSP: the first and last baseline heights and the line height apply last, over the
        // final paint.
        if (firstBaselineToTopHeight >= 0) {
            setFirstBaselineToTopHeight(firstBaselineToTopHeight);
        }
        if (lastBaselineToBottomHeight >= 0) {
            setLastBaselineToBottomHeight(lastBaselineToBottomHeight);
        }
        if (lineHeight >= 0) {
            if (lineHeightUnit == -1) {
                setLineHeightPx(lineHeight);
            } else {
                setLineHeight(lineHeightUnit, lineHeight);
            }
        }
        // AOSP: text views are in the accessibility tree unless told otherwise.
        if (getImportantForAccessibility() == IMPORTANT_FOR_ACCESSIBILITY_AUTO) {
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        }
    }

    /** The TextView array's indices in attribute id order (AOSP's styleables are sorted). */
    private static final int[] TEXT_VIEW_ORDER;
    static {
        Integer[] order = new Integer[TEXT_VIEW_ATTRS.length - AP_COUNT];
        for (int i = 0; i < order.length; i++) {
            order[i] = AP_COUNT + i;
        }
        java.util.Arrays.sort(order, (x, y) -> Integer.compare(TEXT_VIEW_ATTRS[x],
                TEXT_VIEW_ATTRS[y]));
        TEXT_VIEW_ORDER = new int[order.length];
        for (int i = 0; i < order.length; i++) {
            TEXT_VIEW_ORDER[i] = order[i];
        }
    }

    // Derived from AOSP TextView: the text appearance attributes, readTextAppearance,
    // applyTextAppearance, setTypefaceFromAttrs and resolveStyleAndSetTypeface.

    // Enum for the "typeface" XML parameter.
    private static final int DEFAULT_TYPEFACE = -1;
    private static final int SANS = 1;
    private static final int SERIF = 2;
    private static final int MONOSPACE = 3;
    private static final int FONT_WEIGHT_UNSPECIFIED = -1;
    private static final int FONT_WEIGHT_MAX = 1000;
    // Enum for the "ellipsize" XML parameter.
    private static final int ELLIPSIZE_NOT_SET = -1;
    private static final int ELLIPSIZE_START = 1;
    private static final int ELLIPSIZE_MIDDLE = 2;
    private static final int ELLIPSIZE_END = 3;
    private static final int ELLIPSIZE_MARQUEE = 4;

    /**
     * Set of attributes that can be defined in a Text Appearance. This is used to simplify the code
     * that reads these attributes in the constructor and in {@link #setTextAppearance}.
     */
    private static class TextAppearanceAttributes {
        int mTextColorHighlight = 0;
        int mSearchResultHighlightColor = 0;
        int mFocusedSearchResultHighlightColor = 0;
        ColorStateList mTextColor = null;
        ColorStateList mTextColorHint = null;
        ColorStateList mTextColorLink = null;
        int mTextSize = -1;
        int mTextSizeUnit = -1;
        android.os.LocaleList mTextLocales = null;
        String mFontFamily = null;
        Typeface mFontTypeface = null;
        boolean mFontFamilyExplicit = false;
        int mTypefaceIndex = -1;
        int mTextStyle = 0;
        int mFontWeight = FONT_WEIGHT_UNSPECIFIED;
        boolean mAllCaps = false;
        int mShadowColor = 0;
        float mShadowDx = 0, mShadowDy = 0, mShadowRadius = 0;
        boolean mHasElegant = false;
        boolean mElegant = false;
        boolean mHasFallbackLineSpacing = false;
        boolean mFallbackLineSpacing = false;
        boolean mHasLetterSpacing = false;
        float mLetterSpacing = 0;
        String mFontFeatureSettings = null;
        String mFontVariationSettings = null;
        boolean mHasLineBreakStyle = false;
        boolean mHasLineBreakWordStyle = false;
        int mLineBreakStyle = android.graphics.text.LineBreakConfig.LINE_BREAK_STYLE_NONE;
        int mLineBreakWordStyle = android.graphics.text.LineBreakConfig.LINE_BREAK_WORD_STYLE_NONE;
    }

    /**
     * Read the Text Appearance attributes from a given TypedArray and set its values to the given
     * set. If the TypedArray contains a value that was already set in the given attributes, that
     * will be overridden.
     *
     * @param context The Context to be used
     * @param appearance The TypedArray to read properties from
     * @param attributes the TextAppearanceAttributes to fill in
     * @param styleArray Whether the given TypedArray is a style or a TextAppearance. This defines
     *                   what attribute indexes will be used to read the properties.
     */
    private void readTextAppearance(Context context, TypedArray appearance,
            TextAppearanceAttributes attributes, boolean styleArray) {
        final int n = appearance.getIndexCount();
        for (int i = 0; i < n; i++) {
            final int attr = appearance.getIndex(i);
            int index = attr;
            // Translate style array index ids to TextAppearance ids.
            if (styleArray && index >= AP_COUNT) {
                // This value is not part of a Text Appearance and should be ignored.
                continue;
            }
            switch (index) {
                case AP_TEXT_COLOR_HIGHLIGHT:
                    attributes.mTextColorHighlight =
                            appearance.getColor(attr, attributes.mTextColorHighlight);
                    break;
                case AP_SEARCH_RESULT_HIGHLIGHT_COLOR:
                    attributes.mSearchResultHighlightColor =
                            appearance.getColor(attr, attributes.mSearchResultHighlightColor);
                    break;
                case AP_FOCUSED_SEARCH_RESULT_HIGHLIGHT_COLOR:
                    attributes.mFocusedSearchResultHighlightColor =
                            appearance.getColor(attr,
                                    attributes.mFocusedSearchResultHighlightColor);
                    break;
                case AP_TEXT_COLOR:
                    attributes.mTextColor = appearance.getColorStateList(attr);
                    break;
                case AP_TEXT_COLOR_HINT:
                    attributes.mTextColorHint = appearance.getColorStateList(attr);
                    break;
                case AP_TEXT_COLOR_LINK:
                    attributes.mTextColorLink = appearance.getColorStateList(attr);
                    break;
                case AP_TEXT_SIZE:
                    attributes.mTextSize =
                            appearance.getDimensionPixelSize(attr, attributes.mTextSize);
                    attributes.mTextSizeUnit = appearance.peekValue(attr).getComplexUnit();
                    break;
                case AP_TEXT_LOCALE:
                    final String localeString = appearance.getString(attr);
                    if (localeString != null) {
                        final android.os.LocaleList localeList =
                                android.os.LocaleList.forLanguageTags(localeString);
                        if (!localeList.isEmpty()) {
                            attributes.mTextLocales = localeList;
                        }
                    }
                    break;
                case AP_TYPEFACE:
                    attributes.mTypefaceIndex = appearance.getInt(attr, attributes.mTypefaceIndex);
                    if (attributes.mTypefaceIndex != -1 && !attributes.mFontFamilyExplicit) {
                        attributes.mFontFamily = null;
                    }
                    break;
                case AP_FONT_FAMILY:
                    if (!context.isRestricted()) {
                        try {
                            attributes.mFontTypeface = appearance.getFont(attr);
                        } catch (UnsupportedOperationException
                                | android.content.res.Resources.NotFoundException e) {
                            // Expected if it is not a font resource.
                        }
                    }
                    if (attributes.mFontTypeface == null) {
                        attributes.mFontFamily = appearance.getString(attr);
                    }
                    attributes.mFontFamilyExplicit = true;
                    break;
                case AP_TEXT_STYLE:
                    attributes.mTextStyle = appearance.getInt(attr, attributes.mTextStyle);
                    break;
                case AP_TEXT_FONT_WEIGHT:
                    attributes.mFontWeight = appearance.getInt(attr, attributes.mFontWeight);
                    break;
                case AP_TEXT_ALL_CAPS:
                    attributes.mAllCaps = appearance.getBoolean(attr, attributes.mAllCaps);
                    break;
                case AP_SHADOW_COLOR:
                    attributes.mShadowColor = appearance.getInt(attr, attributes.mShadowColor);
                    break;
                case AP_SHADOW_DX:
                    attributes.mShadowDx = appearance.getFloat(attr, attributes.mShadowDx);
                    break;
                case AP_SHADOW_DY:
                    attributes.mShadowDy = appearance.getFloat(attr, attributes.mShadowDy);
                    break;
                case AP_SHADOW_RADIUS:
                    attributes.mShadowRadius = appearance.getFloat(attr, attributes.mShadowRadius);
                    break;
                case AP_ELEGANT_TEXT_HEIGHT:
                    attributes.mHasElegant = true;
                    attributes.mElegant = appearance.getBoolean(attr, attributes.mElegant);
                    break;
                case AP_FALLBACK_LINE_SPACING:
                    attributes.mHasFallbackLineSpacing = true;
                    attributes.mFallbackLineSpacing = appearance.getBoolean(attr,
                            attributes.mFallbackLineSpacing);
                    break;
                case AP_LETTER_SPACING:
                    attributes.mHasLetterSpacing = true;
                    attributes.mLetterSpacing =
                            appearance.getFloat(attr, attributes.mLetterSpacing);
                    break;
                case AP_FONT_FEATURE_SETTINGS:
                    attributes.mFontFeatureSettings = appearance.getString(attr);
                    break;
                case AP_FONT_VARIATION_SETTINGS:
                    attributes.mFontVariationSettings = appearance.getString(attr);
                    break;
                case AP_LINE_BREAK_STYLE:
                    attributes.mHasLineBreakStyle = true;
                    attributes.mLineBreakStyle =
                            appearance.getInt(attr, attributes.mLineBreakStyle);
                    break;
                case AP_LINE_BREAK_WORD_STYLE:
                    attributes.mHasLineBreakWordStyle = true;
                    attributes.mLineBreakWordStyle =
                            appearance.getInt(attr, attributes.mLineBreakWordStyle);
                    break;
                default:
            }
        }
    }

    private void applyTextAppearance(TextAppearanceAttributes attributes) {
        if (attributes.mTextColor != null) {
            setTextColor(attributes.mTextColor);
        }

        if (attributes.mTextColorHint != null) {
            setHintTextColor(attributes.mTextColorHint);
        }

        if (attributes.mTextColorLink != null) {
            setLinkTextColor(attributes.mTextColorLink);
        }

        if (attributes.mTextColorHighlight != 0) {
            setHighlightColor(attributes.mTextColorHighlight);
        }

        if (attributes.mSearchResultHighlightColor != 0) {
            setSearchResultHighlightColor(attributes.mSearchResultHighlightColor);
        }

        if (attributes.mFocusedSearchResultHighlightColor != 0) {
            setFocusedSearchResultHighlightColor(attributes.mFocusedSearchResultHighlightColor);
        }

        if (attributes.mTextSize != -1) {
            mTextSizeUnit = attributes.mTextSizeUnit;
            setRawTextSize(attributes.mTextSize);
        }

        if (attributes.mTextLocales != null) {
            setTextLocales(attributes.mTextLocales);
        }

        if (attributes.mTypefaceIndex != -1 && !attributes.mFontFamilyExplicit) {
            attributes.mFontFamily = null;
        }
        setTypefaceFromAttrs(attributes.mFontTypeface, attributes.mFontFamily,
                attributes.mTypefaceIndex, attributes.mTextStyle, attributes.mFontWeight);

        if (attributes.mShadowColor != 0) {
            setShadowLayer(attributes.mShadowRadius, attributes.mShadowDx, attributes.mShadowDy,
                    attributes.mShadowColor);
        }

        if (attributes.mAllCaps) {
            setAllCaps(true);
        }

        if (attributes.mHasElegant) {
            setElegantTextHeight(attributes.mElegant);
        }

        if (attributes.mHasFallbackLineSpacing) {
            setFallbackLineSpacing(attributes.mFallbackLineSpacing);
        }

        if (attributes.mHasLetterSpacing) {
            setLetterSpacing(attributes.mLetterSpacing);
        }

        if (attributes.mFontFeatureSettings != null) {
            setFontFeatureSettings(attributes.mFontFeatureSettings);
        }

        if (attributes.mFontVariationSettings != null) {
            setFontVariationSettings(attributes.mFontVariationSettings);
        }

        if (attributes.mHasLineBreakStyle || attributes.mHasLineBreakWordStyle) {
            updateLineBreakConfigFromTextAppearance(attributes.mHasLineBreakStyle,
                    attributes.mHasLineBreakWordStyle, attributes.mLineBreakStyle,
                    attributes.mLineBreakWordStyle);
        }
    }

    private void updateLineBreakConfigFromTextAppearance(boolean isLineBreakStyleSpecified,
            boolean isLineBreakWordStyleSpecified, int lineBreakStyle, int lineBreakWordStyle) {
        boolean updated = false;
        if (isLineBreakStyleSpecified && mLineBreakStyle != lineBreakStyle) {
            mLineBreakStyle = lineBreakStyle;
            updated = true;
        }
        if (isLineBreakWordStyleSpecified && mLineBreakWordStyle != lineBreakWordStyle) {
            mLineBreakWordStyle = lineBreakWordStyle;
            updated = true;
        }
        if (updated && mLayout != null) {
            textChanged();
        }
    }

    /**
     * Sets the Typeface taking into account the given attributes.
     *
     * @param typeface a typeface
     * @param familyName family name string, e.g. "serif"
     * @param typefaceIndex an index of the typeface enum, e.g. SANS, SERIF.
     * @param style a typeface style
     * @param weight a weight value for the Typeface or {@code FONT_WEIGHT_UNSPECIFIED}
     *               if not specified.
     */
    private void setTypefaceFromAttrs(Typeface typeface, String familyName, int typefaceIndex,
            int style, int weight) {
        if (typeface == null && familyName != null) {
            // Lookup normal Typeface from system font map.
            final Typeface normalTypeface = Typeface.create(familyName, Typeface.NORMAL);
            resolveStyleAndSetTypeface(normalTypeface, style, weight);
        } else if (typeface != null) {
            resolveStyleAndSetTypeface(typeface, style, weight);
        } else {  // both typeface and familyName is null.
            switch (typefaceIndex) {
                case SANS:
                    resolveStyleAndSetTypeface(Typeface.SANS_SERIF, style, weight);
                    break;
                case SERIF:
                    resolveStyleAndSetTypeface(Typeface.SERIF, style, weight);
                    break;
                case MONOSPACE:
                    resolveStyleAndSetTypeface(Typeface.MONOSPACE, style, weight);
                    break;
                case DEFAULT_TYPEFACE:
                default:
                    resolveStyleAndSetTypeface(null, style, weight);
                    break;
            }
        }
    }

    private void resolveStyleAndSetTypeface(Typeface typeface, int style, int weight) {
        if (weight >= 0) {
            weight = Math.min(FONT_WEIGHT_MAX, weight);
            final boolean italic = (style & Typeface.ITALIC) != 0;
            setTypeface(Typeface.create(typeface, weight, italic));
        } else {
            setTypeface(typeface, style);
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
        mTextSetFromXmlOrResourceId = false;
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
        } else {
            // AOSP: plain text is kept as a String or SpannedString (so it is not laid out as
            // changeable text).
            text = TextUtils.stringOrSpannedString(text);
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
        if (mEditor != null) mEditor.prepareCursorControllers();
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
        if (mEditor != null) mEditor.sendOnTextChanged(start, before, after);
    }

    private void sendAfterTextChanged(CharSequence text) {
        if (mListeners != null && text instanceof android.text.Editable e) {
            for (int i = 0; i < mListeners.size(); i++) {
                mListeners.get(i).afterTextChanged(e);
            }
        }
        // AOSP notifyListeningManagersAfterTextChanged: autofill hears of every change (the
        // user may request autofill on a view not important for it).
        if (getAutofillType() != AUTOFILL_TYPE_NONE) {
            android.view.autofill.AutofillManager afm =
                    getContext().getSystemService(android.view.autofill.AutofillManager.class);
            if (afm != null) {
                afm.notifyValueChanged(this);
            }
        }
    }

    // ---- autofill (AOSP) ----

    /** AOSP {@code isTextAutofillable}: editable text the user can type in. */
    private boolean isTextAutofillable() {
        return mText instanceof android.text.Editable && onCheckIsTextEditor();
    }

    @Override
    public void autofill(android.view.autofill.AutofillValue value) {
        if (!isTextAutofillable()) {
            android.util.Log.w("TextView", "cannot autofill non-editable TextView: " + this);
            return;
        }
        if (value == null || !value.isText()) {
            android.util.Log.w("TextView", "value " + value + " cannot be autofilled into "
                    + this);
            return;
        }
        // AOSP receives it as content from SOURCE_AUTOFILL: the text replaces the old one.
        android.text.Editable e = (android.text.Editable) mText;
        e.replace(0, e.length(), value.getTextValue());
        android.text.Selection.setSelection(e, e.length());
    }

    @Override
    public int getAutofillType() {
        return isTextAutofillable() ? AUTOFILL_TYPE_TEXT : AUTOFILL_TYPE_NONE;
    }

    @Override
    public android.view.autofill.AutofillValue getAutofillValue() {
        return isTextAutofillable()
                ? android.view.autofill.AutofillValue.forText(mText)
                : null;
    }

    @Override
    @droiduin.Internal
    protected void onProvideStructure(android.view.ViewStructure structure, int viewFor,
            int flags) {
        super.onProvideStructure(structure, viewFor, flags);
        if (viewFor == VIEW_STRUCTURE_FOR_AUTOFILL) {
            // What the user typed is sensitive; text from the app's resources is not.
            structure.setDataIsSensitive(!mTextSetFromXmlOrResourceId);
            structure.setText(mText);
            structure.setMinTextEms(getMinEms());
            structure.setMaxTextEms(getMaxEms());
            int maxLength = -1;
            for (android.text.InputFilter filter : getFilters()) {
                if (filter instanceof android.text.InputFilter.LengthFilter lf) {
                    maxLength = lf.getMax();
                    break;
                }
            }
            structure.setMaxTextLength(maxLength);
        } else if (!hasPasswordTransformationMethod()) {
            structure.setText(mText, getSelectionStart(), getSelectionEnd());
        }
        structure.setHint(getHint());
        structure.setInputType(getInputType());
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
                    if (!isFocused()) mEditor.mSelectionMoved = true;
                }
                invalidate();
                imeChanged();
                // AOSP: once both ends are set (Selection sets the start as intermediate).
                if ((text.getSpanFlags(what) & android.text.Spanned.SPAN_INTERMEDIATE) == 0) {
                    if (mEditor != null) {
                        mEditor.refreshTextActionMode();
                        if (!hasSelection()
                                && mEditor.getTextActionMode() == null && hasTransientState()) {
                            // User generated selection has been removed.
                            setHasTransientState(false);
                        }
                    }
                    onSelectionChanged(getSelectionStart(), getSelectionEnd());
                }
            } else if (what instanceof android.text.style.UpdateLayout
                    || what instanceof android.text.style.ParagraphStyle
                    || what instanceof android.text.style.MetricAffectingSpan) {
                textChangedCheckingSize();
            } else if (what instanceof android.text.style.UpdateAppearance
                    || what instanceof android.text.style.CharacterStyle) {
                invalidate();
                if (mEditor != null) mEditor.invalidateHandlesAndActionMode();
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
        mTextSetFromXmlOrResourceId = true;
    }

    public final void setText(int resid, android.widget.TextView.BufferType type) {
        setText(getContext().getResources().getText(resid), type);
        mTextSetFromXmlOrResourceId = true;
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
        mHint = TextUtils.stringOrSpannedString(hint);
        // AOSP: the hint has its own layout, which counts in the height even under text.
        if (mLayout != null) {
            textChangedCheckingSize();
        }
        if (mText.length() == 0) {
            invalidate();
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

    /** A change that needs new layouts and a layout pass. */
    private void textChanged() {
        mTransformed = null;
        nullLayouts();
        requestLayout();
        invalidate();
    }

    /**
     * After the text (or the hint shown for it) changed (AOSP {@code checkForRelayout}): a view
     * whose width can't change (not wrap_content, or equal minimum and maximum widths) gets a
     * new layout now, and without a layout pass if its height is fixed or stays the same; a
     * player's ticking time text then doesn't lay out the whole window on every update.
     */
    private void textChangedCheckingSize() {
        mTransformed = null;
        if (mLayout == null) {
            textChanged();
            return;
        }
        final android.view.ViewGroup.LayoutParams lp = getLayoutParams();
        final int physicalWidth = getWidth() - getCompoundPaddingLeft() - getCompoundPaddingRight();
        // If we have a fixed width, we can just swap in a new text layout
        // if the text height stays the same or if the view height is fixed.
        if (lp != null
                && (lp.width != android.view.ViewGroup.LayoutParams.WRAP_CONTENT
                        || (mMaxWidthMode == mMinWidthMode && mMaxWidth == mMinWidth))
                && (mHint == null || mHintLayout != null)
                && physicalWidth > 0) {
            // Static width, so try making a new text layout.
            int oldht = mLayout.getHeight();
            int want = mHorizontallyScrolling
                    ? scrollingWidth(transformedText(), physicalWidth) : mLayout.getWidth();
            // The hint may be gone while its old layout still is there (setHint(null)).
            int hintWant = mHint == null || mHintLayout == null ? 0 : mHorizontallyScrolling
                    ? scrollingWidth(mHint, physicalWidth) : mHintLayout.getWidth();

            /*
             * No need to bring the text into view, since the size is not
             * changing (unless we do the requestLayout(), in which case it
             * will happen at measure).
             */
            makeNewLayout(want, hintWant, UNKNOWN_BORING, UNKNOWN_BORING, physicalWidth, false);

            if (mEllipsize != TextUtils.TruncateAt.MARQUEE) {
                // In a fixed-height view, so use our new text layout.
                if (lp.height != android.view.ViewGroup.LayoutParams.WRAP_CONTENT
                        && lp.height != android.view.ViewGroup.LayoutParams.MATCH_PARENT) {
                    autoSizeText();
                    invalidate();
                    return;
                }

                // Dynamic height, but height has stayed the same,
                // so use our new text layout.
                if (mLayout.getHeight() == oldht
                        && (mHintLayout == null || mHintLayout.getHeight() == oldht)) {
                    autoSizeText();
                    invalidate();
                    return;
                }
            }

            // We lose: the height has changed and we have a dynamic height.
            // Request a new view layout using our new text layout.
            requestLayout();
            invalidate();
        } else {
            // Dynamic width, so we have no choice but to request a new
            // view layout with a new text layout.
            textChanged();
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
            // Do not auto-size right after setting the text size (AOSP).
            mAutoSizer.skipNext();
            setRawTextSize(px);
        }
    }

    /** AOSP {@code setRawTextSize}: a new size in pixels, laid out again. */
    private void setRawTextSize(float size) {
        if (size != mTextSize) {
            mTextSize = size;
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

    /** The maximum line count, or -1 if a maximum height in pixels was set (AOSP). */
    public int getMaxLines() {
        return mMaxMode == LINES ? mMaximum : -1;
    }

    public void setMaxLines(int maxLines) {
        mMaximum = maxLines;
        mMaxMode = LINES;
        requestLayout();
        invalidate();
    }

    /** The minimum line count, or -1 if a minimum height in pixels was set (AOSP). */
    public int getMinLines() {
        return mMinMode == LINES ? mMinimum : -1;
    }

    public void setMinLines(int minLines) {
        mMinimum = minLines;
        mMinMode = LINES;
        requestLayout();
        invalidate();
    }

    public void setLines(int lines) {
        mMaximum = mMinimum = lines;
        mMaxMode = mMinMode = LINES;
        requestLayout();
        invalidate();
    }

    public void setSingleLine() {
        setSingleLine(true);
    }

    public void setSingleLine(boolean singleLine) {
        applySingleLine(singleLine);
    }

    /**
     * AOSP {@code applySingleLine} (transformation and max lines changed): one unwrapped,
     * sideways-scrolling line, or wrapped lines with no maximum.
     */
    private void applySingleLine(boolean singleLine) {
        mSingleLine = singleLine;
        mTransformed = null;
        if (singleLine) {
            setLines(1);
            setHorizontallyScrolling(true);
        } else {
            setMaxLines(Integer.MAX_VALUE);
            setHorizontallyScrolling(false);
        }
        if (mLayout != null) {
            textChanged();
        }
    }

    public android.text.TextUtils.TruncateAt getEllipsize() {
        return mEllipsize;
    }

    /** START and MIDDLE apply to single-line text only, as on Android; MARQUEE does not scroll. */
    public void setEllipsize(android.text.TextUtils.TruncateAt where) {
        if (mEllipsize != where) {
            mEllipsize = where;
            if (mLayout != null) {
                textChanged();
            }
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
        // AOSP getTextForAccessibility: the displayed (transformed) text, e.g. all caps.
        if (!isPasswordForAccessibility() && mText.length() > 0) {
            event.getText().add(transformedText());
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
        // AOSP getTextForAccessibility: the hint, else the displayed (transformed) text: an
        // all-caps button reads "CANCEL", a password its dots.
        info.setText(showingHint ? mHint : transformedText());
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

    // Derived from AOSP TextView: makeNewLayout, makeSingleLayout, onMeasure, desired,
    // getDesiredHeight, assumeLayout, getLayoutAlignment, the vertical offsets, getBaseline and
    // onDraw's layout, clip and offsets.

    private static final int LINES = 1;
    private static final int EMS = LINES;
    private static final int PIXELS = 2;
    private static final int FALLBACK_LINE_SPACING_NONE = 0;
    private static final int FALLBACK_LINE_SPACING_STATIC_LAYOUT_ONLY = 1;
    private static final int FALLBACK_LINE_SPACING_ALL = 2;
    private static final BoringLayout.Metrics UNKNOWN_BORING = new BoringLayout.Metrics();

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

    /**
     * The displayed text (AOSP {@code mTransformed}): through the transformation method and,
     * on a single line, with line feeds as spaces; cached until the text changes.
     */
    private CharSequence transformedText() {
        if (mTransformed == null) {
            CharSequence t = mTransformation == null ? mText
                    : mTransformation.getTransformation(mText, this);
            if (t == null) {
                t = "";
            }
            mTransformed = mSingleLine ? singleLine(t) : t;
        }
        return mTransformed;
    }

    private TextPaint paint() {
        if (mPaint == null) {
            mPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
            mPaint.density = getResources().getDisplayMetrics().density;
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
     * The text layout; null until the view is measured or drawn (as AOSP). Unlike AOSP, a view
     * that was measured gets one for its size after a change dropped it: an app read the
     * layout of a GONE ViewSwitcher child (measured, never laid out) after setText.
     */
    public final Layout getLayout() {
        if (mLayout == null && (isLaidOut() || getMeasuredWidth() > 0)) {
            int width = (isLaidOut() ? getWidth() : getMeasuredWidth())
                    - getCompoundPaddingLeft() - getCompoundPaddingRight();
            width = Math.max(0, width);
            makeNewLayout(scrollingWidth(transformedText(), width),
                    mHint == null ? width : scrollingWidth(mHint, width),
                    UNKNOWN_BORING, UNKNOWN_BORING, width, false);
        }
        return mLayout;
    }

    /** The hint's layout (AOSP's {@code getHintLayout}). */
    @droiduin.Internal
    public final Layout getHintLayout() {
        return mHintLayout;
    }

    public int getLineHeight() {
        return Math.round(paint().getFontMetricsInt(null) * mSpacingMult + mSpacingAdd);
    }

    public int getLineCount() {
        return mLayout != null ? mLayout.getLineCount() : 0;
    }

    private Layout.Alignment getLayoutAlignment() {
        Layout.Alignment alignment;
        switch (getTextAlignment()) {
            case TEXT_ALIGNMENT_GRAVITY:
                switch (mGravity & Gravity.RELATIVE_HORIZONTAL_GRAVITY_MASK) {
                    case Gravity.START:
                        alignment = Layout.Alignment.ALIGN_NORMAL;
                        break;
                    case Gravity.END:
                        alignment = Layout.Alignment.ALIGN_OPPOSITE;
                        break;
                    case Gravity.LEFT:
                        alignment = Layout.Alignment.ALIGN_LEFT;
                        break;
                    case Gravity.RIGHT:
                        alignment = Layout.Alignment.ALIGN_RIGHT;
                        break;
                    case Gravity.CENTER_HORIZONTAL:
                        alignment = Layout.Alignment.ALIGN_CENTER;
                        break;
                    default:
                        alignment = Layout.Alignment.ALIGN_NORMAL;
                        break;
                }
                break;
            case TEXT_ALIGNMENT_TEXT_START:
                alignment = Layout.Alignment.ALIGN_NORMAL;
                break;
            case TEXT_ALIGNMENT_TEXT_END:
                alignment = Layout.Alignment.ALIGN_OPPOSITE;
                break;
            case TEXT_ALIGNMENT_CENTER:
                alignment = Layout.Alignment.ALIGN_CENTER;
                break;
            case TEXT_ALIGNMENT_VIEW_START:
                alignment = (getLayoutDirection() == LAYOUT_DIRECTION_RTL)
                        ? Layout.Alignment.ALIGN_RIGHT : Layout.Alignment.ALIGN_LEFT;
                break;
            case TEXT_ALIGNMENT_VIEW_END:
                alignment = (getLayoutDirection() == LAYOUT_DIRECTION_RTL)
                        ? Layout.Alignment.ALIGN_LEFT : Layout.Alignment.ALIGN_RIGHT;
                break;
            case TEXT_ALIGNMENT_INHERIT:
                // This should never happen as we have already resolved the text alignment
                // but better safe than sorry so we just fall through
            default:
                alignment = Layout.Alignment.ALIGN_NORMAL;
                break;
        }
        return alignment;
    }

    private boolean isFallbackLineSpacingForBoringLayout() {
        return mUseFallbackLineSpacing == FALLBACK_LINE_SPACING_ALL;
    }

    private boolean isFallbackLineSpacingForStaticLayout() {
        return mUseFallbackLineSpacing == FALLBACK_LINE_SPACING_ALL
                || mUseFallbackLineSpacing == FALLBACK_LINE_SPACING_STATIC_LAYOUT_ONLY;
    }

    /** The layouts are stale: rebuilt at the next measure or draw (AOSP). */
    private void nullLayouts() {
        mLayout = mHintLayout = null;
        mLayoutWidth = -1;
        mBoring = mHintBoring = null;
        if (mEditor != null) mEditor.prepareCursorControllers();
    }

    /** Makes a new layout for the current size (AOSP): before the first measure or after a
     * change while laid out. */
    private void assumeLayout() {
        int width = getWidth() - getCompoundPaddingLeft() - getCompoundPaddingRight();
        if (width < 1) {
            width = 0;
        }
        int physicalWidth = width;
        makeNewLayout(scrollingWidth(transformedText(), physicalWidth),
                mHint == null ? physicalWidth : scrollingWidth(mHint, physicalWidth),
                UNKNOWN_BORING, UNKNOWN_BORING, physicalWidth, false);
    }

    /**
     * The layout width of {@code text} in a content box {@code physicalWidth} wide. AOSP lays
     * a horizontally scrolling text out {@code VERY_WIDE} and scrolls it into the box
     * (bringTextIntoView); here it is laid out as wide as its widest line, at least the box,
     * which places it the same way.
     */
    private int scrollingWidth(CharSequence text, int physicalWidth) {
        if (!mHorizontallyScrolling
                || (mEllipsize != null && mEllipsize != TextUtils.TruncateAt.MARQUEE
                        && getKeyListener() == null)) {
            return physicalWidth;
        }
        return Math.max(physicalWidth, (int) Math.ceil(Layout.getDesiredWidthWithLimit(text, 0,
                text.length(), paint(), textDir(), Float.MAX_VALUE, mUseBoundsForWidth)));
    }

    private android.text.TextDirectionHeuristic textDir() {
        if (mTextDir == null) {
            mTextDir = getTextDirectionHeuristic();
        }
        return mTextDir;
    }

    /**
     * The width passed in is now the desired layout width,
     * not the full view width with padding.
     */
    private void makeNewLayout(int wantWidth, int hintWidth, BoringLayout.Metrics boring,
            BoringLayout.Metrics hintBoring, int ellipsisWidth, boolean bringIntoView) {
        // Update "old" cached values
        mOldMaximum = mMaximum;
        mOldMaxMode = mMaxMode;

        if (wantWidth < 0) {
            wantWidth = 0;
        }
        if (hintWidth < 0) {
            hintWidth = 0;
        }
        mLayoutWidth = ellipsisWidth;
        final TextPaint paint = paint();

        Layout.Alignment alignment = getLayoutAlignment();
        boolean shouldEllipsize = mEllipsize != null && getKeyListener() == null;
        // ponytail: marquee does not scroll. AOSP shows an XML marquee idle with END_SMALL
        // (a two-dot "‥"), which TruncateAt lacks, so it ellipsizes at the end with "…".
        TextUtils.TruncateAt effectiveEllipsize = mEllipsize == TextUtils.TruncateAt.MARQUEE
                && mMarqueeShowsEllipsis ? TextUtils.TruncateAt.END : mEllipsize;
        textDir();

        mLayout = makeSingleLayout(wantWidth, boring, ellipsisWidth, alignment, shouldEllipsize,
                effectiveEllipsize);

        shouldEllipsize = mEllipsize != null;
        mHintLayout = null;

        if (mHint != null) {
            if (shouldEllipsize) hintWidth = wantWidth;

            if (hintBoring == UNKNOWN_BORING) {
                hintBoring = BoringLayout.isBoring(mHint, paint, mTextDir,
                        isFallbackLineSpacingForBoringLayout(), mHintBoring);
                if (hintBoring != null) {
                    mHintBoring = hintBoring;
                }
            }

            if (hintBoring != null) {
                if (hintBoring.width <= hintWidth
                        && (!shouldEllipsize || hintBoring.width <= ellipsisWidth)) {
                    mHintLayout = BoringLayout.make(mHint, paint,
                            hintWidth, alignment, mSpacingMult, mSpacingAdd,
                            hintBoring, mIncludePad);
                } else if (shouldEllipsize && hintBoring.width <= hintWidth) {
                    mHintLayout = BoringLayout.make(mHint, paint,
                            hintWidth, alignment, mSpacingMult, mSpacingAdd,
                            hintBoring, mIncludePad, effectiveEllipsize,
                            ellipsisWidth);
                }
            }
            if (mHintLayout == null) {
                StaticLayout.Builder builder = StaticLayout.Builder.obtain(mHint, 0,
                        mHint.length(), paint, hintWidth)
                        .setAlignment(alignment)
                        .setTextDirection(mTextDir)
                        .setLineSpacing(mSpacingAdd, mSpacingMult)
                        .setIncludePad(mIncludePad)
                        .setUseLineSpacingFromFallbacks(isFallbackLineSpacingForStaticLayout())
                        .setBreakStrategy(mBreakStrategy)
                        .setHyphenationFrequency(mHyphenationFrequency)
                        .setLineBreakConfig(lineBreakConfig())
                        .setJustificationMode(mJustificationMode)
                        .setMaxLines(mMaxMode == LINES ? mMaximum : Integer.MAX_VALUE)
                        .setUseBoundsForWidth(mUseBoundsForWidth);
                if (shouldEllipsize) {
                    builder.setEllipsize(effectiveEllipsize)
                            .setEllipsizedWidth(ellipsisWidth);
                }
                mHintLayout = builder.build();
            }
        }

        if (mEditor != null) mEditor.prepareCursorControllers();
    }

    /** AOSP: editable, selectable or spannable text gets a {@link android.text.DynamicLayout}. */
    private boolean useDynamicLayout() {
        return isTextSelectable() || mText instanceof android.text.Spannable;
    }

    private Layout makeSingleLayout(int wantWidth, BoringLayout.Metrics boring, int ellipsisWidth,
            Layout.Alignment alignment, boolean shouldEllipsize,
            TextUtils.TruncateAt effectiveEllipsize) {
        final CharSequence transformed = transformedText();
        final TextPaint paint = paint();
        Layout result = null;
        if (useDynamicLayout()) {
            final android.text.DynamicLayout.Builder builder =
                    android.text.DynamicLayout.Builder.obtain(mText, paint, wantWidth)
                    .setDisplayText(transformed)
                    .setAlignment(alignment)
                    .setTextDirection(mTextDir)
                    .setLineSpacing(mSpacingAdd, mSpacingMult)
                    .setIncludePad(mIncludePad)
                    .setUseLineSpacingFromFallbacks(isFallbackLineSpacingForStaticLayout())
                    .setBreakStrategy(mBreakStrategy)
                    .setHyphenationFrequency(mHyphenationFrequency)
                    .setLineBreakConfig(lineBreakConfig())
                    .setJustificationMode(mJustificationMode)
                    .setUseBoundsForWidth(mUseBoundsForWidth)
                    .setEllipsize(getKeyListener() == null ? effectiveEllipsize : null)
                    .setEllipsizedWidth(ellipsisWidth);
            result = builder.build();
        } else {
            if (boring == UNKNOWN_BORING) {
                boring = BoringLayout.isBoring(transformed, paint, mTextDir,
                        isFallbackLineSpacingForBoringLayout(), mBoring);
                if (boring != null) {
                    mBoring = boring;
                }
            }

            if (boring != null) {
                if (boring.width <= wantWidth
                        && (effectiveEllipsize == null || boring.width <= ellipsisWidth)) {
                    result = new BoringLayout(transformed, paint, wantWidth, alignment,
                            mSpacingMult, mSpacingAdd, mIncludePad,
                            isFallbackLineSpacingForBoringLayout(), wantWidth, null, boring,
                            mUseBoundsForWidth, mShiftDrawingOffsetForStartOverhang, null);
                } else if (shouldEllipsize && boring.width <= wantWidth) {
                    result = new BoringLayout(transformed, paint, wantWidth, alignment,
                            mSpacingMult, mSpacingAdd, mIncludePad,
                            isFallbackLineSpacingForBoringLayout(), ellipsisWidth,
                            effectiveEllipsize, boring, mUseBoundsForWidth,
                            mShiftDrawingOffsetForStartOverhang, null);
                }
            }
        }
        if (result == null) {
            StaticLayout.Builder builder = StaticLayout.Builder.obtain(transformed,
                    0, transformed.length(), paint, wantWidth)
                    .setAlignment(alignment)
                    .setTextDirection(mTextDir)
                    .setLineSpacing(mSpacingAdd, mSpacingMult)
                    .setIncludePad(mIncludePad)
                    .setUseLineSpacingFromFallbacks(isFallbackLineSpacingForStaticLayout())
                    .setBreakStrategy(mBreakStrategy)
                    .setHyphenationFrequency(mHyphenationFrequency)
                    .setLineBreakConfig(lineBreakConfig())
                    .setJustificationMode(mJustificationMode)
                    .setMaxLines(mMaxMode == LINES ? mMaximum : Integer.MAX_VALUE)
                    .setUseBoundsForWidth(mUseBoundsForWidth);
            if (shouldEllipsize) {
                builder.setEllipsize(effectiveEllipsize)
                        .setEllipsizedWidth(ellipsisWidth);
            }
            result = builder.build();
        }
        return result;
    }

    private static int desired(Layout layout, boolean useBoundsForWidth) {
        int n = layout.getLineCount();
        CharSequence text = layout.getText();
        float max = 0;

        // if any line was wrapped, we can't use it.
        // but it's ok for the last line not to have a newline

        for (int i = 0; i < n - 1; i++) {
            if (text.charAt(layout.getLineEnd(i) - 1) != '\n') {
                return -1;
            }
        }

        for (int i = 0; i < n; i++) {
            max = Math.max(max, layout.getLineMax(i));
        }

        if (useBoundsForWidth) {
            max = Math.max(max, layout.computeDrawingBoundingBox().width());
        }

        return (int) Math.ceil(max);
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int widthMode = MeasureSpec.getMode(widthMeasureSpec);
        int heightMode = MeasureSpec.getMode(heightMeasureSpec);
        int widthSize = MeasureSpec.getSize(widthMeasureSpec);
        int heightSize = MeasureSpec.getSize(heightMeasureSpec);

        int width;
        int height;

        BoringLayout.Metrics boring = UNKNOWN_BORING;
        BoringLayout.Metrics hintBoring = UNKNOWN_BORING;

        final TextPaint paint = paint();
        final CharSequence transformed = transformedText();
        textDir();

        int des = -1;
        boolean fromexisting = false;
        final float widthLimit = (widthMode == MeasureSpec.AT_MOST)
                ?  (float) widthSize : Float.MAX_VALUE;

        if (widthMode == MeasureSpec.EXACTLY) {
            // Parent has told us how big to be. So be it.
            width = widthSize;
        } else {
            if (mLayout != null && mEllipsize == null) {
                des = desired(mLayout, mUseBoundsForWidth);
            }

            if (des < 0) {
                boring = BoringLayout.isBoring(transformed, paint, mTextDir,
                        isFallbackLineSpacingForBoringLayout(), mBoring);
                if (boring != null) {
                    mBoring = boring;
                }
            } else {
                fromexisting = true;
            }

            if (boring == null || boring == UNKNOWN_BORING) {
                if (des < 0) {
                    des = (int) Math.ceil(Layout.getDesiredWidthWithLimit(transformed, 0,
                            transformed.length(), paint, mTextDir, widthLimit,
                            mUseBoundsForWidth));
                }
                width = des;
            } else {
                if (mUseBoundsForWidth) {
                    android.graphics.RectF bbox = boring.getDrawingBoundingBox();
                    float rightMax = Math.max(bbox.right, boring.width);
                    float leftMin = Math.min(bbox.left, 0);
                    width = Math.max(boring.width, (int) Math.ceil(rightMax - leftMin));
                } else {
                    width = boring.width;
                }
            }

            for (int i = 1; i < 4; i += 2) {
                if (mDrawables[i] != null) {
                    width = Math.max(width, mDrawables[i].getBounds().width());
                }
            }

            if (mHint != null) {
                int hintDes = -1;
                int hintWidth;

                if (mHintLayout != null && mEllipsize == null) {
                    hintDes = desired(mHintLayout, mUseBoundsForWidth);
                }

                if (hintDes < 0) {
                    hintBoring = BoringLayout.isBoring(mHint, paint, mTextDir,
                            isFallbackLineSpacingForBoringLayout(), mHintBoring);
                    if (hintBoring != null) {
                        mHintBoring = hintBoring;
                    }
                }

                if (hintBoring == null || hintBoring == UNKNOWN_BORING) {
                    if (hintDes < 0) {
                        hintDes = (int) Math.ceil(Layout.getDesiredWidthWithLimit(mHint, 0,
                                mHint.length(), paint, mTextDir, widthLimit,
                                mUseBoundsForWidth));
                    }
                    hintWidth = hintDes;
                } else {
                    hintWidth = hintBoring.width;
                }

                if (hintWidth > width) {
                    width = hintWidth;
                }
            }

            width += getCompoundPaddingLeft() + getCompoundPaddingRight();

            if (mMaxWidthMode == EMS) {
                width = Math.min(width, mMaxWidth * getLineHeight());
            } else {
                width = Math.min(width, mMaxWidth);
            }

            if (mMinWidthMode == EMS) {
                width = Math.max(width, mMinWidth * getLineHeight());
            } else {
                width = Math.max(width, mMinWidth);
            }

            // Check against our minimum width
            width = Math.max(width, getSuggestedMinimumWidth());

            if (widthMode == MeasureSpec.AT_MOST) {
                width = Math.min(widthSize, width);
            }
        }

        int want = width - getCompoundPaddingLeft() - getCompoundPaddingRight();
        int unpaddedWidth = want;

        if (mHorizontallyScrolling) want = scrollingWidth(transformed, unpaddedWidth);

        int hintWant = mHorizontallyScrolling && mHint != null
                ? scrollingWidth(mHint, unpaddedWidth) : want;
        int hintWidth = (mHintLayout == null) ? hintWant : mHintLayout.getWidth();

        if (mLayout == null) {
            makeNewLayout(want, hintWant, boring, hintBoring,
                          width - getCompoundPaddingLeft() - getCompoundPaddingRight(), false);
        } else {
            final boolean layoutChanged = (mLayout.getWidth() != want) || (hintWidth != hintWant)
                    || (mLayoutWidth
                            != width - getCompoundPaddingLeft() - getCompoundPaddingRight());

            final boolean widthChanged = (mHint == null) && (mEllipsize == null)
                    && (want > mLayout.getWidth())
                    && (mLayout instanceof BoringLayout
                            || (fromexisting && des >= 0 && des <= want));

            final boolean maximumChanged = (mMaxMode != mOldMaxMode) || (mMaximum != mOldMaximum);

            if (layoutChanged || maximumChanged) {
                if (!maximumChanged && widthChanged) {
                    mLayout.increaseWidthTo(want);
                    mLayoutWidth = width - getCompoundPaddingLeft() - getCompoundPaddingRight();
                } else {
                    makeNewLayout(want, hintWant, boring, hintBoring,
                            width - getCompoundPaddingLeft() - getCompoundPaddingRight(), false);
                }
            } else {
                // Nothing has changed
            }
        }

        if (heightMode == MeasureSpec.EXACTLY) {
            // Parent has told us how big to be. So be it.
            height = heightSize;
            mDesiredHeightAtMeasure = -1;
        } else {
            int desired = getDesiredHeight();

            height = desired;
            mDesiredHeightAtMeasure = desired;

            if (heightMode == MeasureSpec.AT_MOST) {
                height = Math.min(desired, heightSize);
            }
        }

        int unpaddedHeight = height - getCompoundPaddingTop() - getCompoundPaddingBottom();
        if (mMaxMode == LINES && mLayout.getLineCount() > mMaximum) {
            unpaddedHeight = Math.min(unpaddedHeight, mLayout.getLineTop(mMaximum));
        }

        if (!(mMovement != null
                || mLayout.getWidth() > unpaddedWidth
                || mLayout.getHeight() > unpaddedHeight)) {
            scrollTo(0, 0);
        }

        setMeasuredDimension(width, height);
    }

    private int getDesiredHeight() {
        return Math.max(
                getDesiredHeight(mLayout, true),
                getDesiredHeight(mHintLayout, mEllipsize != null));
    }

    private int getDesiredHeight(Layout layout, boolean cap) {
        if (layout == null) {
            return 0;
        }

        /*
        * Don't cap the hint to a certain number of lines.
        * (Do cap it, though, if we have a maximum pixel height.)
        */
        int desired = layout.getHeight(cap);

        final int drawableHeightLeft = mDrawables[0] != null
                ? mDrawables[0].getBounds().height() : 0;
        final int drawableHeightRight = mDrawables[2] != null
                ? mDrawables[2].getBounds().height() : 0;
        desired = Math.max(desired, drawableHeightLeft);
        desired = Math.max(desired, drawableHeightRight);

        int linecount = layout.getLineCount();
        final int padding = getCompoundPaddingTop() + getCompoundPaddingBottom();
        desired += padding;

        if (mMaxMode != LINES) {
            desired = Math.min(desired, mMaximum);
        } else if (cap && linecount > mMaximum && (layout instanceof android.text.DynamicLayout
                || layout instanceof BoringLayout)) {
            desired = layout.getLineTop(mMaximum);

            desired = Math.max(desired, drawableHeightLeft);
            desired = Math.max(desired, drawableHeightRight);

            desired += padding;
            linecount = mMaximum;
        }

        if (mMinMode == LINES) {
            if (linecount < mMinimum) {
                desired += getLineHeight() * (mMinimum - linecount);
            }
        } else {
            desired = Math.max(desired, mMinimum);
        }

        // Check against our minimum height
        desired = Math.max(desired, getSuggestedMinimumHeight());

        return desired;
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        // Auto-size once the width and height are known.
        autoSizeText();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        // A frame that differs from the measured size (or no measure at all): lay out again.
        if (mLayout != null
                && w - getCompoundPaddingLeft() - getCompoundPaddingRight() != mLayoutWidth) {
            nullLayouts();
        }
    }

    private int getBoxHeight(Layout l) {
        int padding = (l == mHintLayout)
                ? getCompoundPaddingTop() + getCompoundPaddingBottom()
                : getExtendedPaddingTop() + getExtendedPaddingBottom();
        return getMeasuredHeight() - padding;
    }

    /**
     * AOSP's hidden {@code getVerticalOffset}: the text block's offset from the top of the
     * extended padding per vertical gravity (apps reach it by reflection, e.g. to place a
     * custom cursor); the hint's unless {@code forceNormal}.
     */
    int getVerticalOffset(boolean forceNormal) {
        int voffset = 0;
        final int gravity = mGravity & Gravity.VERTICAL_GRAVITY_MASK;

        Layout l = mLayout;
        if (!forceNormal && mText.length() == 0 && mHintLayout != null) {
            l = mHintLayout;
        }

        if (gravity != Gravity.TOP) {
            int boxht = getBoxHeight(l);
            int textht = l.getHeight();

            if (textht < boxht) {
                if (gravity == Gravity.BOTTOM) {
                    voffset = boxht - textht;
                } else { // (gravity == Gravity.CENTER_VERTICAL)
                    voffset = (boxht - textht) >> 1;
                }
            }
        }
        return voffset;
    }

    @Override
    public int getBaseline() {
        if (mLayout == null) {
            return super.getBaseline();
        }

        return getBaselineOffset() + mLayout.getLineBaseline(0);
    }

    int getBaselineOffset() {
        int voffset = 0;
        if ((mGravity & Gravity.VERTICAL_GRAVITY_MASK) != Gravity.TOP) {
            voffset = getVerticalOffset(true);
        }

        return getExtendedPaddingTop() + voffset;
    }

    @Override
    protected void onDraw(android.graphics.Canvas canvas) {
        drawCompoundDrawables(canvas);

        int color = mCurTextColor;

        if (mLayout == null) {
            assumeLayout();
        }

        Layout layout = mLayout;

        if (mHint != null && mText.length() == 0) {
            if (mHintTextColor != null) {
                color = mCurHintTextColor;
            }

            layout = mHintLayout;
        }
        if (layout.getText().length() == 0 && mEditor == null) {
            return; // nothing to draw
        }

        final TextPaint paint = paint();
        paint.setColor(color);
        paint.drawableState = getDrawableState();
        if (mLinkTextColor != null) {
            paint.linkColor = mLinkTextColor.getColorForState(paint.drawableState, 0);
        }

        final int saveCount = canvas.save();

        final int compoundPaddingLeft = getCompoundPaddingLeft();
        final int compoundPaddingTop = getCompoundPaddingTop();
        final int compoundPaddingRight = getCompoundPaddingRight();
        final int compoundPaddingBottom = getCompoundPaddingBottom();
        final int scrollX = getScrollX();
        final int scrollY = getScrollY();
        final int right = getRight();
        final int left = getLeft();
        final int bottom = getBottom();
        final int top = getTop();

        int extendedPaddingTop = getExtendedPaddingTop();
        int extendedPaddingBottom = getExtendedPaddingBottom();

        final int vspace = bottom - top - compoundPaddingBottom - compoundPaddingTop;
        final int maxScrollY = mLayout.getHeight() - vspace;

        float clipLeft = compoundPaddingLeft + scrollX;
        float clipTop = (scrollY == 0) ? 0 : extendedPaddingTop + scrollY;
        float clipRight = right - left - compoundPaddingRight + scrollX;
        float clipBottom = bottom - top + scrollY
                - ((scrollY == maxScrollY) ? 0 : extendedPaddingBottom);

        if (mShadowRadius != 0) {
            clipLeft += Math.min(0, mShadowDx - mShadowRadius);
            clipRight += Math.max(0, mShadowDx + mShadowRadius);

            clipTop += Math.min(0, mShadowDy - mShadowRadius);
            clipBottom += Math.max(0, mShadowDy + mShadowRadius);
        }

        canvas.clipRect(clipLeft, clipTop, clipRight, clipBottom);

        int voffsetText = 0;
        int voffsetCursor = 0;

        // translate in by our padding
        /* shortcircuit calling getVerticaOffset() */
        if ((mGravity & Gravity.VERTICAL_GRAVITY_MASK) != Gravity.TOP) {
            voffsetText = getVerticalOffset(false);
            voffsetCursor = getVerticalOffset(true);
        }
        canvas.translate(compoundPaddingLeft, extendedPaddingTop + voffsetText);
        final int cursorOffsetVertical = voffsetCursor - voffsetText;

        drawHighlights(canvas);
        if (mEditor != null) {
            mEditor.drawHighlight(canvas, mLayout, paint, mHighlightColor, cursorOffsetVertical);
            mEditor.drawCursor(canvas, cursorOffsetVertical);
            paint.setColor(color);
        } else if (mMovement != null && (isFocused() || isPressed())) {
            drawSelection(canvas, paint);
            paint.setColor(color);
        }
        layout.draw(canvas);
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

    /**
     * AOSP shouldAdvanceFocusOnEnter: Enter moves focus instead of inserting a newline in
     * editable one-line fields, and in email addresses and subjects.
     */
    private boolean shouldAdvanceFocusOnEnter() {
        if (getKeyListener() == null) {
            return false;
        }
        if (mSingleLine) {
            return true;
        }
        final int type = getInputType();
        if ((type & android.text.InputType.TYPE_MASK_CLASS)
                == android.text.InputType.TYPE_CLASS_TEXT) {
            final int variation = type & android.text.InputType.TYPE_MASK_VARIATION;
            return variation == android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
                    || variation == android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_SUBJECT;
        }
        return false;
    }

    /** AOSP getActionIdForEnterEvent: a one-line field's Enter action, else IME_NULL. */
    private int getActionIdForEnterEvent() {
        return mSingleLine ? getImeOptions() & android.view.inputmethod.EditorInfo.IME_MASK_ACTION
                : android.view.inputmethod.EditorInfo.IME_NULL;
    }

    @Override
    public boolean onKeyDown(int keyCode, android.view.KeyEvent event) {
        if (!isEnabled()) {
            return super.onKeyDown(keyCode, event);
        }
        switch (keyCode) {
            // Has to be done on key down (and not on key up) to correctly be intercepted.
            case android.view.KeyEvent.KEYCODE_BACK:
                if (mEditor != null && mEditor.getTextActionMode() != null) {
                    stopTextActionMode();
                    return true;
                }
                break;
            case android.view.KeyEvent.KEYCODE_ENTER:
            case android.view.KeyEvent.KEYCODE_NUMPAD_ENTER:
                // AOSP doKeyDown: the editor action listener first, with the field's Enter
                // action; then a field that moves focus on Enter (one line) never takes the
                // newline, and a click listener gets the key instead.
                if (event.hasNoModifiers()) {
                    if (mEditorActionListener != null && mEditorActionListener.onEditorAction(
                            this, getActionIdForEnterEvent(), event)) {
                        mEnterDown = true;
                        return true;
                    }
                    if ((event.getFlags() & android.view.KeyEvent.FLAG_EDITOR_ACTION) != 0
                            || shouldAdvanceFocusOnEnter()) {
                        return hasOnClickListeners() ? super.onKeyDown(keyCode, event) : true;
                    }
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
        if ((keyCode == android.view.KeyEvent.KEYCODE_ENTER
                || keyCode == android.view.KeyEvent.KEYCODE_NUMPAD_ENTER)
                && event.hasNoModifiers()) {
            // AOSP onKeyUp: the listener that took the press hears the release; else a field
            // that moves focus on Enter moves it down, unless a click listener takes the key.
            if (mEditorActionListener != null && mEnterDown) {
                mEnterDown = false;
                if (mEditorActionListener.onEditorAction(this, getActionIdForEnterEvent(),
                        event)) {
                    return true;
                }
            }
            if (((event.getFlags() & android.view.KeyEvent.FLAG_EDITOR_ACTION) != 0
                    || shouldAdvanceFocusOnEnter()) && !hasOnClickListeners()) {
                final android.view.View v = focusSearch(FOCUS_DOWN);
                if (v != null) {
                    if (!v.requestFocus(FOCUS_DOWN)) {
                        throw new IllegalStateException("focus search returned a view "
                                + "that wasn't able to take focus!");
                    }
                    super.onKeyUp(keyCode, event);
                    return true;
                }
            }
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
        // AOSP: the editor first (cursor at the tap, onTakeFocus, select all on focus; or the
        // controllers and action mode go), then the View.
        if (mEditor != null) {
            mEditor.onFocusChanged(focused, direction);
        } else if (focused && mMovement != null && mText instanceof android.text.Spannable sp) {
            mMovement.onTakeFocus(this, sp, direction);
        }
        super.onFocusChanged(focused, direction, previouslyFocusedRect);
        if (mEditor != null && !focused) {
            mEditor.stopBlink();
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasWindowFocus) {
        super.onWindowFocusChanged(hasWindowFocus);
        if (mEditor != null) mEditor.onWindowFocusChanged(hasWindowFocus);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (mEditor != null) mEditor.onAttachedToWindow();
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        if (mEditor != null) mEditor.onDetachedFromWindow();
    }

    @Override
    protected void onVisibilityChanged(android.view.View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        if (mEditor != null && visibility != VISIBLE) {
            mEditor.hideCursorAndSpanControllers();
            stopTextActionMode();
        }
    }

    @Override
    protected void onScrollChanged(int horiz, int vert, int oldHoriz, int oldVert) {
        super.onScrollChanged(horiz, vert, oldHoriz, oldVert);
        if (mEditor != null) {
            mEditor.onScrollChanged();
        }
    }

    @Override
    public void setEnabled(boolean enabled) {
        if (enabled == isEnabled()) {
            return;
        }
        super.setEnabled(enabled);
        // Will change text color
        if (mEditor != null) {
            mEditor.prepareCursorControllers();

            // start or stop the cursor blinking as appropriate
            mEditor.makeBlink();
        }
    }

    /** AOSP {@code isFromPrimePointer}: whether the event is from the first pointer down. */
    boolean isFromPrimePointer(android.view.MotionEvent event, boolean fromHandleView) {
        boolean res = true;
        if (mPrimePointerId == NO_POINTER_ID)  {
            mPrimePointerId = event.getPointerId(0);
            mIsPrimePointerFromHandleView = fromHandleView;
        } else if (mPrimePointerId != event.getPointerId(0)) {
            res = mIsPrimePointerFromHandleView && fromHandleView;
        }
        if (event.getActionMasked() == android.view.MotionEvent.ACTION_UP
            || event.getActionMasked() == android.view.MotionEvent.ACTION_CANCEL) {
            mPrimePointerId = -1;
        }
        return res;
    }

    /** AOSP: the editor's cursor and selection gestures, then the View's, then the movement. */
    @Override
    public boolean onTouchEvent(android.view.MotionEvent event) {
        mLastInputSource = event.getSource();
        final int action = event.getActionMasked();
        if (mEditor != null) {
            if (!isFromPrimePointer(event, false)) {
                return true;
            }

            mEditor.onTouchEvent(event);

            if (mEditor.mInsertionPointCursorController != null
                    && mEditor.mInsertionPointCursorController.isCursorBeingModified()) {
                return true;
            }
            if (mEditor.mSelectionModifierCursorController != null
                    && mEditor.mSelectionModifierCursorController.isDragAcceleratorActive()) {
                return true;
            }
        }

        final boolean superResult = super.onTouchEvent(event);

        /*
         * Don't handle the release after a long press, because it will move the selection away from
         * whatever the menu action was trying to affect. If the long press should have triggered an
         * insertion action mode, we can now actually show it.
         */
        if (mEditor != null && mEditor.mDiscardNextActionUp
                && action == android.view.MotionEvent.ACTION_UP) {
            mEditor.mDiscardNextActionUp = false;
            if (mEditor.mIsInsertionActionModeStartPending) {
                mEditor.startInsertionActionMode();
                mEditor.mIsInsertionActionModeStartPending = false;
            }
            return superResult;
        }

        final boolean touchIsFinished = (action == android.view.MotionEvent.ACTION_UP)
                && (mEditor == null || !mEditor.mIgnoreActionUpEvent) && isFocused();

        if ((mMovement != null || onCheckIsTextEditor()) && isEnabled()
                && mText instanceof android.text.Spannable spannable && getLayout() != null) {
            boolean handled = false;

            if (mMovement != null) {
                handled |= mMovement.onTouchEvent(this, spannable, event);
            }

            final boolean textIsSelectable = isTextSelectable();
            if (touchIsFinished && mLinksClickable && mAutoLinkMask != 0 && textIsSelectable) {
                // The LinkMovementMethod which should handle taps on links has not been installed
                // on non editable text that support text selection.
                // We reproduce its behavior here to open links for these.
                android.text.style.ClickableSpan[] links = spannable.getSpans(getSelectionStart(),
                    getSelectionEnd(), android.text.style.ClickableSpan.class);

                if (links.length > 0) {
                    links[0].onClick(this);
                    handled = true;
                }
            }

            if (touchIsFinished && (isTextEditable() || textIsSelectable)) {
                // Droiduin: the input method shows from the focus change (showSoftInputOnFocus),
                // not here (AOSP viewClicked and showSoftInput).

                // The above condition ensures that the mEditor is not null
                mEditor.onTouchUpEvent(event);

                handled = true;
            }

            if (handled) {
                return true;
            }
        }

        return superResult;
    }

    @Override
    public boolean performLongClick() {
        boolean handled = false;
        boolean performedHapticFeedback = false;

        if (mEditor != null) {
            mEditor.mIsBeingLongClicked = true;
        }

        if (super.performLongClick()) {
            handled = true;
            performedHapticFeedback = true;
        }

        if (mEditor != null) {
            handled |= mEditor.performLongClick(handled);
            mEditor.mIsBeingLongClicked = false;
        }

        if (handled) {
            if (!performedHapticFeedback) {
              performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
            }
            if (mEditor != null) mEditor.mDiscardNextActionUp = true;
        }

        return handled;
    }

    @Override
    protected void onCreateContextMenu(android.view.ContextMenu menu) {
        if (mEditor != null) {
            mEditor.onCreateContextMenu(menu);
        }
    }

    @Override
    public boolean showContextMenu() {
        if (mEditor != null) {
            mEditor.setContextMenuAnchor(Float.NaN, Float.NaN);
        }
        return super.showContextMenu();
    }

    @Override
    public boolean showContextMenu(float x, float y) {
        if (mEditor != null) {
            mEditor.setContextMenuAnchor(x, y);
        }
        return super.showContextMenu(x, y);
    }

    // ---------------------------------------------------------------------------------------
    // Text selection and action modes (AOSP TextView's hidden helpers for the Editor)

    static final int ID_SELECT_ALL = android.R.id.selectAll;
    static final int ID_UNDO = android.R.id.undo;
    static final int ID_REDO = android.R.id.redo;
    static final int ID_CUT = android.R.id.cut;
    static final int ID_COPY = android.R.id.copy;
    static final int ID_PASTE = android.R.id.paste;
    static final int ID_SHARE = android.R.id.shareText;
    static final int ID_PASTE_AS_PLAIN_TEXT = android.R.id.pasteAsPlainText;
    static final int ID_AUTOFILL = android.R.id.autofill;

    /** When the last cut or copy was, or 0 after a paste (AOSP). */
    static long sLastCutCopyOrTextChangedTime;

    private static final int NO_POINTER_ID = -1;
    /** The prime pointer id, used to disallow multi-touch interaction (AOSP). */
    private int mPrimePointerId = NO_POINTER_ID;
    /** Whether the prime pointer is from the event delivered to selection handle or insertion handle. */
    private boolean mIsPrimePointerFromHandleView;
    /** The source of the last touch (AOSP {@code mLastInputSource}). */
    private int mLastInputSource = android.view.InputDevice.SOURCE_UNKNOWN;

    /**
     * Returns true when need to show UIs, e.g. floating toolbar, etc, for finger based
     * interaction (AOSP: a mouse selects without handles or the floating toolbar).
     */
    final boolean showUIForTouchScreen() {
        return (mLastInputSource & android.view.InputDevice.SOURCE_TOUCHSCREEN)
                == android.view.InputDevice.SOURCE_TOUCHSCREEN;
    }

    boolean isTextEditable() {
        return mText instanceof android.text.Editable && onCheckIsTextEditor() && isEnabled();
    }

    /**
     * Test based on the <i>intrinsic</i> charateristics of the TextView.
     * The text must be spannable and the movement method must allow for arbitary selection.
     *
     * See also {@link #canSelectText()}.
     */
    boolean textCanBeSelected() {
        // prepareCursorController() relies on this method.
        // If you change this condition, make sure prepareCursorController is called anywhere
        // the value of this condition might be changed.
        if (mMovement == null || !mMovement.canSelectArbitrarily()) return false;
        return isTextEditable()
                || (isTextSelectable() && mText instanceof android.text.Spannable && isEnabled());
    }

    /**
     * Test based on the <i>intrinsic</i> charateristics of the TextView.
     * The text must be spannable and the movement method must allow for arbitary selection.
     */
    boolean canSelectText() {
        return mText.length() != 0 && mEditor != null && mEditor.hasSelectionController();
    }

    boolean hasPasswordTransformationMethod() {
        return mTransformation instanceof android.text.method.PasswordTransformationMethod;
    }

    boolean canCut() {
        if (hasPasswordTransformationMethod()) {
            return false;
        }
        return mText.length() > 0 && hasSelection() && mText instanceof android.text.Editable
                && mEditor != null && mKeyListener != null;
    }

    boolean canCopy() {
        if (hasPasswordTransformationMethod()) {
            return false;
        }
        return mText.length() > 0 && hasSelection() && mEditor != null;
    }

    /** AOSP: from an Activity (one can start the chooser), as {@code config_textShareSupported}. */
    boolean canShare() {
        android.content.Context context = getContext();
        while (context instanceof android.content.ContextWrapper wrapper
                && !(context instanceof android.app.Activity)) {
            context = wrapper.getBaseContext();
        }
        if (!(context instanceof android.app.Activity)) {
            return false;
        }
        return canCopy();
    }

    boolean canPaste() {
        final android.content.ClipboardManager clipboard =
                getContext().getSystemService(android.content.ClipboardManager.class);
        return mText instanceof android.text.Editable
                && mEditor != null && mKeyListener != null
                && getSelectionStart() >= 0
                && getSelectionEnd() >= 0
                && clipboard != null && clipboard.hasPrimaryClip();
    }

    boolean canPasteAsPlainText() {
        if (!canPaste()) {
            return false;
        }

        final android.content.ClipDescription description = getContext()
                .getSystemService(android.content.ClipboardManager.class)
                .getPrimaryClipDescription();
        if (description == null) {
            return false;
        }
        final boolean isPlainType = description.hasMimeType(
                android.content.ClipDescription.MIMETYPE_TEXT_PLAIN);
        return (isPlainType && description.isStyledText())
                || description.hasMimeType(android.content.ClipDescription.MIMETYPE_TEXT_HTML);
    }

    boolean canSelectAllText() {
        return canSelectText() && !hasPasswordTransformationMethod()
                && !(getSelectionStart() == 0 && getSelectionEnd() == mText.length());
    }

    boolean selectAllText() {
        if (mEditor != null) {
            // Hide the toolbar before changing the selection to avoid flickering.
            hideFloatingToolbar(FLOATING_TOOLBAR_SELECT_ALL_REFRESH_DELAY);
        }
        final int length = mText.length();
        android.text.Selection.setSelection((android.text.Spannable) mText, 0, length);
        return length > 0;
    }

    private static final int FLOATING_TOOLBAR_SELECT_ALL_REFRESH_DELAY = 500;

    String getSelectedText() {
        if (!hasSelection()) {
            return null;
        }

        final int start = getSelectionStart();
        final int end = getSelectionEnd();
        return String.valueOf(
                start > end ? mText.subSequence(end, start) : mText.subSequence(start, end));
    }

    boolean isSelectAllOnFocus() {
        return mSelectAllOnFocus;
    }

    boolean isInBatchEditMode() {
        return mBatchEditNesting > 0;
    }

    java.util.Locale getTextServicesLocale() {
        return getTextLocale();
    }

    void stopTextActionMode() {
        if (mEditor != null) {
            mEditor.stopTextActionMode();
        }
    }

    void hideFloatingToolbar(int durationMs) {
        if (mEditor != null) {
            mEditor.hideFloatingToolbar(durationMs);
        }
    }

    int viewportToContentHorizontalOffset() {
        return getCompoundPaddingLeft() - getScrollX();
    }

    int viewportToContentVerticalOffset() {
        int offset = getExtendedPaddingTop() - getScrollY();
        if ((mGravity & Gravity.VERTICAL_GRAVITY_MASK) != Gravity.TOP) {
            offset += getVerticalOffset(false);
        }
        return offset;
    }

    private static final float[] TEMP_POSITION = new float[2];

    /** AOSP: whether the position, in this view, is visible through all its parents. */
    boolean isPositionVisible(final float positionX, final float positionY) {
        synchronized (TEMP_POSITION) {
            final float[] position = TEMP_POSITION;
            position[0] = positionX;
            position[1] = positionY;
            android.view.View view = this;

            while (view != null) {
                if (view != this) {
                    // Local scroll is already taken into account in positionX/Y
                    position[0] -= view.getScrollX();
                    position[1] -= view.getScrollY();
                }

                if (position[0] < 0 || position[1] < 0 || position[0] > view.getWidth()
                        || position[1] > view.getHeight()) {
                    return false;
                }

                if (!view.getMatrix().isIdentity()) {
                    view.getMatrix().mapPoints(position);
                }

                position[0] += view.getLeft();
                position[1] += view.getTop();

                final android.view.ViewParent parent = view.getParent();
                if (parent instanceof android.view.View) {
                    view = (android.view.View) parent;
                } else {
                    // We've reached the ViewRoot, stop iterating
                    view = null;
                }
            }
        }

        // We've been able to walk up the view hierarchy and the position was never clipped
        return true;
    }

    float convertToLocalHorizontalCoordinate(float x) {
        x -= getTotalPaddingLeft();
        // Clamp the position to inside of the view.
        x = Math.max(0.0f, x);
        x = Math.min(getWidth() - getTotalPaddingRight() - 1, x);
        x += getScrollX();
        return x;
    }

    int getLineAtCoordinate(float y) {
        y -= getTotalPaddingTop();
        // Clamp the position to inside of the view.
        y = Math.max(0.0f, y);
        y = Math.min(getHeight() - getTotalPaddingBottom() - 1, y);
        y += getScrollY();
        return getLayout().getLineForVertical((int) y);
    }

    int getOffsetAtCoordinate(int line, float x) {
        x = convertToLocalHorizontalCoordinate(x);
        return getLayout().getOffsetForHorizontal(line, x);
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
        if (mLayout == null) {
            assumeLayout();
        }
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
            case ALIGN_LEFT:
                grav = 1;
                break;
            case ALIGN_RIGHT:
                grav = -1;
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
            r.offset(getCompoundPaddingLeft(), getExtendedPaddingTop() + getVerticalOffset(true));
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
        return mEditor != null && mEditor.mTouchFocusSelected;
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
    /**
     * The top padding plus, when more lines than maxLines exist, the space above the shown
     * lines per vertical gravity (AOSP).
     */
    public int getExtendedPaddingTop() {
        if (mMaxMode != LINES) {
            return getCompoundPaddingTop();
        }

        if (mLayout == null) {
            assumeLayout();
        }

        if (mLayout.getLineCount() <= mMaximum) {
            return getCompoundPaddingTop();
        }

        int top = getCompoundPaddingTop();
        int bottom = getCompoundPaddingBottom();
        int viewht = getHeight() - top - bottom;
        int layoutht = mLayout.getLineTop(mMaximum);

        if (layoutht >= viewht) {
            return top;
        }

        final int gravity = mGravity & Gravity.VERTICAL_GRAVITY_MASK;
        if (gravity == Gravity.TOP) {
            return top;
        } else if (gravity == Gravity.BOTTOM) {
            return top + viewht - layoutht;
        } else { // (gravity == Gravity.CENTER_VERTICAL)
            return top + (viewht - layoutht) / 2;
        }
    }

    /**
     * The bottom padding plus, when more lines than maxLines exist, the space below the shown
     * lines per vertical gravity (AOSP).
     */
    public int getExtendedPaddingBottom() {
        if (mMaxMode != LINES) {
            return getCompoundPaddingBottom();
        }

        if (mLayout == null) {
            assumeLayout();
        }

        if (mLayout.getLineCount() <= mMaximum) {
            return getCompoundPaddingBottom();
        }

        int top = getCompoundPaddingTop();
        int bottom = getCompoundPaddingBottom();
        int viewht = getHeight() - top - bottom;
        int layoutht = mLayout.getLineTop(mMaximum);

        if (layoutht >= viewht) {
            return bottom;
        }

        final int gravity = mGravity & Gravity.VERTICAL_GRAVITY_MASK;
        if (gravity == Gravity.TOP) {
            return bottom + viewht - layoutht;
        } else if (gravity == Gravity.BOTTOM) {
            return bottom;
        } else { // (gravity == Gravity.CENTER_VERTICAL)
            return bottom + (viewht - layoutht) / 2;
        }
    }

    private int getBottomVerticalOffset(boolean forceNormal) {
        int voffset = 0;
        final int gravity = mGravity & Gravity.VERTICAL_GRAVITY_MASK;

        Layout l = mLayout;
        if (!forceNormal && mText.length() == 0 && mHintLayout != null) {
            l = mHintLayout;
        }

        if (gravity != Gravity.BOTTOM) {
            int boxht = getBoxHeight(l);
            int textht = l.getHeight();

            if (textht < boxht) {
                if (gravity == Gravity.TOP) {
                    voffset = boxht - textht;
                } else { // (gravity == Gravity.CENTER_VERTICAL)
                    voffset = (boxht - textht) >> 1;
                }
            }
        }
        return voffset;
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
        if (mLayout == null) {
            if (bounds != null) {
                bounds.set(0, 0, 0, 0);
            }
            return 0;
        } else {
            int baseline = mLayout.getLineBounds(line, bounds);

            int voffset = getExtendedPaddingTop();
            if ((mGravity & Gravity.VERTICAL_GRAVITY_MASK) != Gravity.TOP) {
                voffset += getVerticalOffset(true);
            }
            if (bounds != null) {
                bounds.offset(getCompoundPaddingLeft(), voffset);
            }
            return baseline + voffset;
        }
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
        return mMaxWidthMode == EMS ? mMaxWidth : -1;
    }
    public int getMaxHeight() {
        return mMaxMode == PIXELS ? mMaximum : -1;
    }
    public int getMaxWidth() {
        return mMaxWidthMode == PIXELS ? mMaxWidth : -1;
    }
    public int getMinEms() {
        return mMinWidthMode == EMS ? mMinWidth : -1;
    }
    public int getMinHeight() {
        return mMinMode == PIXELS ? mMinimum : -1;
    }
    public int getMinWidth() {
        return mMinWidthMode == PIXELS ? mMinWidth : -1;
    }
    public android.graphics.Paint.FontMetrics getMinimumFontMetrics() {
        return mMinimumFontMetrics;
    }
    public final android.text.method.MovementMethod getMovementMethod() {
        return mMovement;
    }
    /** AOSP: the offset at the line and horizontal position, clamped inside the view. */
    public int getOffsetForPosition(float p0, float p1) {
        if (getLayout() == null) return -1;
        final int line = getLineAtCoordinate(p1);
        final int offset = getOffsetAtCoordinate(line, p0);
        return offset;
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
    private android.widget.Scroller mScroller;
    /** The insertion cursor drawable (AOSP), loaded from {@link #mCursorDrawableRes}. */
    private android.graphics.drawable.Drawable mCursorDrawable;
    /** {@code textCursorDrawable} of the style or theme; 0 once the app set a drawable. */
    private int mCursorDrawableRes;

    public android.graphics.drawable.Drawable getTextCursorDrawable() {
        if (mCursorDrawable == null && mCursorDrawableRes != 0) {
            mCursorDrawable = getContext().getDrawable(mCursorDrawableRes);
        }
        return mCursorDrawable;
    }
    public android.text.TextDirectionHeuristic getTextDirectionHeuristic() {
        if (mTransformation instanceof android.text.method.PasswordTransformationMethod) {
            // passwords fields should be LTR
            return android.text.TextDirectionHeuristics.LTR;
        }

        // ponytail: AOSP resolves phone-number input by the locale's digits; LTR here.
        if ((getInputType() & android.text.InputType.TYPE_MASK_CLASS)
                == android.text.InputType.TYPE_CLASS_PHONE) {
            return android.text.TextDirectionHeuristics.LTR;
        }

        // Always need to resolve layout direction first
        final boolean defaultIsRtl = (getLayoutDirection() == LAYOUT_DIRECTION_RTL);

        // Now, we can select the heuristic
        switch (getTextDirection()) {
            default:
            case TEXT_DIRECTION_FIRST_STRONG:
                return (defaultIsRtl ? android.text.TextDirectionHeuristics.FIRSTSTRONG_RTL :
                        android.text.TextDirectionHeuristics.FIRSTSTRONG_LTR);
            case TEXT_DIRECTION_ANY_RTL:
                return android.text.TextDirectionHeuristics.ANYRTL_LTR;
            case TEXT_DIRECTION_LTR:
                return android.text.TextDirectionHeuristics.LTR;
            case TEXT_DIRECTION_RTL:
                return android.text.TextDirectionHeuristics.RTL;
            case TEXT_DIRECTION_LOCALE:
                return android.text.TextDirectionHeuristics.LOCALE;
            case TEXT_DIRECTION_FIRST_STRONG_LTR:
                return android.text.TextDirectionHeuristics.FIRSTSTRONG_LTR;
            case TEXT_DIRECTION_FIRST_STRONG_RTL:
                return android.text.TextDirectionHeuristics.FIRSTSTRONG_RTL;
        }
    }
    public java.util.Locale getTextLocale() {
        return getTextLocales().get(0);
    }
    public android.os.LocaleList getTextLocales() {
        return mTextLocales != null ? mTextLocales : android.os.LocaleList.getDefault();
    }
    /** AOSP's {@code LineBreakConfig.getLineBreakConfig} of the line break and word styles. */
    private android.graphics.text.LineBreakConfig lineBreakConfig() {
        return new android.graphics.text.LineBreakConfig.Builder()
                .setLineBreakStyle(mLineBreakStyle)
                .setLineBreakWordStyle(mLineBreakWordStyle).build();
    }
    /** AOSP: a copy of the paint with the line breaking, direction and hyphenation. */
    public android.text.PrecomputedText.Params getTextMetricsParams() {
        return new android.text.PrecomputedText.Params.Builder(new TextPaint(paint()))
                .setLineBreakConfig(lineBreakConfig())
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
        return getExtendedPaddingBottom() + getBottomVerticalOffset(true);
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
        return getExtendedPaddingTop() + getVerticalOffset(true);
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
        return mUseFallbackLineSpacing == FALLBACK_LINE_SPACING_ALL;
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
            availableHeight = getMeasuredHeight() - getExtendedPaddingBottom()
                    - getExtendedPaddingTop();
        }
        final float optimal = mAutoSizer.autoSize(availableWidth, availableHeight);
        if (optimal > 0 && optimal != mTextSize) {
            mTextSize = optimal;
            mTextSizeUnit = TypedValue.COMPLEX_UNIT_PX;
            mPaintDirty = true;
            final int physicalWidth =
                    getWidth() - getCompoundPaddingLeft() - getCompoundPaddingRight();
            makeNewLayout(mHorizontallyScrolling
                            ? scrollingWidth(transformedText(), physicalWidth) : availableWidth,
                    0 /* hintWidth */, UNKNOWN_BORING, UNKNOWN_BORING, physicalWidth,
                    false /* bringIntoView */);
            invalidate();
        }
    }

    /** Whether the text at {@code sizePx} fits in lines and height (AOSP). */
    boolean textFitsAt(TextPaint probe, int sizePx, int width, int height) {
        final CharSequence text = transformedText();
        probe.setTextSize(sizePx);
        final StaticLayout layout = StaticLayout.Builder.obtain(text, 0, text.length(), probe,
                width)
                .setAlignment(getLayoutAlignment())
                .setLineSpacing(mSpacingAdd, mSpacingMult)
                .setIncludePad(mIncludePad)
                .setUseLineSpacingFromFallbacks(isFallbackLineSpacingForStaticLayout())
                .setBreakStrategy(mBreakStrategy)
                .setHyphenationFrequency(mHyphenationFrequency)
                .setJustificationMode(mJustificationMode)
                .setMaxLines(mMaxMode == LINES ? mMaximum : Integer.MAX_VALUE)
                .setTextDirection(getTextDirectionHeuristic())
                .setUseBoundsForWidth(mUseBoundsForWidth)
                .build();
        final int maxLines = getMaxLines();
        return (maxLines == -1 || layout.getLineCount() <= maxLines)
                && layout.getHeight() <= height;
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
            if (mEditor != null) {
                mEditor.makeBlink();
                // InsertionPointCursorController depends on mCursorVisible
                mEditor.prepareCursorControllers();
            }
        }
    }
    public void setCustomInsertionActionModeCallback(android.view.ActionMode.Callback p0) {
        mCustomInsertionActionModeCallback = p0;
    }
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
        mMinWidthMode = mMaxWidthMode = EMS;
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
        final int fallbackStrategy;
        if (p0) {
            fallbackStrategy = FALLBACK_LINE_SPACING_ALL;
        } else {
            fallbackStrategy = FALLBACK_LINE_SPACING_NONE;
        }
        if (mUseFallbackLineSpacing != fallbackStrategy) {
            mUseFallbackLineSpacing = fallbackStrategy;
            if (mLayout != null) {
                textChanged();
            }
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
    /**
     * AOSP's override, which also moves the editor's error popup and restarts a marquee
     * stopped by a relayout: here the error shows as a tooltip and a marquee does not scroll,
     * so neither has anything to update.
     */
    @Override
    protected boolean setFrame(int l, int t, int r, int b) {
        return super.setFrame(l, t, r, b);
    }
    public void setFreezesText(boolean p0) {
        mFreezesText = p0;
    }
    public void setHeight(int p0) {
        mMaximum = mMinimum = p0;
        mMaxMode = mMinMode = PIXELS;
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
        // AOSP: one line unless multi-line text.
        final boolean singleLine = (p0 & (android.text.InputType.TYPE_MASK_CLASS
                | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE))
                != (android.text.InputType.TYPE_CLASS_TEXT
                        | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        if (mSingleLine != singleLine) {
            applySingleLine(singleLine);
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
        mMaxWidthMode = EMS;
        requestLayout();
        invalidate();
    }
    public void setMaxHeight(int p0) {
        mMaximum = p0;
        mMaxMode = PIXELS;
        requestLayout();
        invalidate();
    }
    public void setMaxWidth(int p0) {
        mMaxWidth = p0;
        mMaxWidthMode = PIXELS;
        requestLayout();
        invalidate();
    }
    public void setMinEms(int p0) {
        mMinWidth = p0;
        mMinWidthMode = EMS;
        requestLayout();
        invalidate();
    }
    public void setMinHeight(int p0) {
        mMinimum = p0;
        mMinMode = PIXELS;
        requestLayout();
        invalidate();
    }
    public void setMinWidth(int p0) {
        mMinWidth = p0;
        mMinWidthMode = PIXELS;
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
            if (mEditor != null) mEditor.prepareCursorControllers();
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
        final TypedArray ta = p0.obtainStyledAttributes(p1, APPEARANCE_ATTRS);
        final TextAppearanceAttributes attributes = new TextAppearanceAttributes();
        readTextAppearance(p0, ta, attributes, false /* styleArray */);
        ta.recycle();
        applyTextAppearance(attributes);
    }
    public void setTextClassifier(android.view.textclassifier.TextClassifier p0) {
        mTextClassifier = p0;
    }
    /** As AOSP: shown once the cursor is next loaded (an editor keeps the one it drew). */
    public void setTextCursorDrawable(android.graphics.drawable.Drawable p0) {
        mCursorDrawable = p0;
        mCursorDrawableRes = 0;
        if (mEditor != null) {
            mEditor.loadCursorDrawable();
        }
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

        // Called by setText above, but safer in case of future code changes
        mEditor.prepareCursorControllers();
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
    public void setTextSelectHandle(android.graphics.drawable.Drawable p0) {
        mTextSelectHandle = java.util.Objects.requireNonNull(p0,
                "The text select handle should not be null.");
        mTextSelectHandleRes = 0;
        if (mEditor != null) {
            mEditor.loadHandleDrawables(true /* overwrite */);
        }
    }
    public void setTextSelectHandle(int p0) {
        if (p0 == 0) {
            throw new IllegalArgumentException(
                    "The text select handle should be a valid drawable resource id.");
        }
        setTextSelectHandle(getContext().getDrawable(p0));
    }
    public void setTextSelectHandleLeft(android.graphics.drawable.Drawable p0) {
        mTextSelectHandleLeft = java.util.Objects.requireNonNull(p0,
                "The text select handle should not be null.");
        mTextSelectHandleLeftRes = 0;
        if (mEditor != null) {
            mEditor.loadHandleDrawables(true /* overwrite */);
        }
    }
    public void setTextSelectHandleLeft(int p0) {
        if (p0 == 0) {
            throw new IllegalArgumentException(
                    "The text select handle should be a valid drawable resource id.");
        }
        setTextSelectHandleLeft(getContext().getDrawable(p0));
    }
    public void setTextSelectHandleRight(android.graphics.drawable.Drawable p0) {
        mTextSelectHandleRight = java.util.Objects.requireNonNull(p0,
                "The text select handle should not be null.");
        mTextSelectHandleRightRes = 0;
        if (mEditor != null) {
            mEditor.loadHandleDrawables(true /* overwrite */);
        }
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
        mMinWidthMode = mMaxWidthMode = PIXELS;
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
