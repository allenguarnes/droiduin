package android.content.res;

/**
 * Droiduin's Configuration: the device configuration fields and the plain
 * accessors resources need. Members that need system services or ICU stay
 * {@link droiduin.NotImplemented}.
 */
public final class Configuration implements java.lang.Comparable<android.content.res.Configuration>, android.os.Parcelable {
    public static final int COLOR_MODE_HDR_MASK = 12;
    public static final int COLOR_MODE_HDR_NO = 4;
    public static final int COLOR_MODE_HDR_SHIFT = 2;
    public static final int COLOR_MODE_HDR_UNDEFINED = 0;
    public static final int COLOR_MODE_HDR_YES = 8;
    public static final int COLOR_MODE_UNDEFINED = 0;
    public static final int COLOR_MODE_WIDE_COLOR_GAMUT_MASK = 3;
    public static final int COLOR_MODE_WIDE_COLOR_GAMUT_NO = 1;
    public static final int COLOR_MODE_WIDE_COLOR_GAMUT_UNDEFINED = 0;
    public static final int COLOR_MODE_WIDE_COLOR_GAMUT_YES = 2;
    public static final android.os.Parcelable.Creator<android.content.res.Configuration> CREATOR = null;
    public static final int DENSITY_DPI_UNDEFINED = 0;
    public static final int FONT_WEIGHT_ADJUSTMENT_UNDEFINED = 2147483647;
    public static final int GRAMMATICAL_GENDER_FEMININE = 2;
    public static final int GRAMMATICAL_GENDER_MASCULINE = 3;
    public static final int GRAMMATICAL_GENDER_NEUTRAL = 1;
    public static final int GRAMMATICAL_GENDER_NOT_SPECIFIED = 0;
    public static final int HARDKEYBOARDHIDDEN_NO = 1;
    public static final int HARDKEYBOARDHIDDEN_UNDEFINED = 0;
    public static final int HARDKEYBOARDHIDDEN_YES = 2;
    public static final int KEYBOARDHIDDEN_NO = 1;
    public static final int KEYBOARDHIDDEN_UNDEFINED = 0;
    public static final int KEYBOARDHIDDEN_YES = 2;
    public static final int KEYBOARD_12KEY = 3;
    public static final int KEYBOARD_NOKEYS = 1;
    public static final int KEYBOARD_QWERTY = 2;
    public static final int KEYBOARD_UNDEFINED = 0;
    public static final int MNC_ZERO = 65535;
    public static final int NAVIGATIONHIDDEN_NO = 1;
    public static final int NAVIGATIONHIDDEN_UNDEFINED = 0;
    public static final int NAVIGATIONHIDDEN_YES = 2;
    public static final int NAVIGATION_DPAD = 2;
    public static final int NAVIGATION_NONAV = 1;
    public static final int NAVIGATION_TRACKBALL = 3;
    public static final int NAVIGATION_UNDEFINED = 0;
    public static final int NAVIGATION_WHEEL = 4;
    public static final int ORIENTATION_LANDSCAPE = 2;
    public static final int ORIENTATION_PORTRAIT = 1;
    @Deprecated public static final int ORIENTATION_SQUARE = 3;
    public static final int ORIENTATION_UNDEFINED = 0;
    public static final int SCREENLAYOUT_LAYOUTDIR_LTR = 64;
    public static final int SCREENLAYOUT_LAYOUTDIR_MASK = 192;
    public static final int SCREENLAYOUT_LAYOUTDIR_RTL = 128;
    public static final int SCREENLAYOUT_LAYOUTDIR_SHIFT = 6;
    public static final int SCREENLAYOUT_LAYOUTDIR_UNDEFINED = 0;
    public static final int SCREENLAYOUT_LONG_MASK = 48;
    public static final int SCREENLAYOUT_LONG_NO = 16;
    public static final int SCREENLAYOUT_LONG_UNDEFINED = 0;
    public static final int SCREENLAYOUT_LONG_YES = 32;
    public static final int SCREENLAYOUT_ROUND_MASK = 768;
    public static final int SCREENLAYOUT_ROUND_NO = 256;
    public static final int SCREENLAYOUT_ROUND_UNDEFINED = 0;
    public static final int SCREENLAYOUT_ROUND_YES = 512;
    public static final int SCREENLAYOUT_SIZE_LARGE = 3;
    public static final int SCREENLAYOUT_SIZE_MASK = 15;
    public static final int SCREENLAYOUT_SIZE_NORMAL = 2;
    public static final int SCREENLAYOUT_SIZE_SMALL = 1;
    public static final int SCREENLAYOUT_SIZE_UNDEFINED = 0;
    public static final int SCREENLAYOUT_SIZE_XLARGE = 4;
    public static final int SCREENLAYOUT_UNDEFINED = 0;
    public static final int SCREEN_HEIGHT_DP_UNDEFINED = 0;
    public static final int SCREEN_WIDTH_DP_UNDEFINED = 0;
    public static final int SMALLEST_SCREEN_WIDTH_DP_UNDEFINED = 0;
    public static final int TOUCHSCREEN_FINGER = 3;
    public static final int TOUCHSCREEN_NOTOUCH = 1;
    @Deprecated public static final int TOUCHSCREEN_STYLUS = 2;
    public static final int TOUCHSCREEN_UNDEFINED = 0;
    public static final int UI_MODE_NIGHT_MASK = 48;
    public static final int UI_MODE_NIGHT_NO = 16;
    public static final int UI_MODE_NIGHT_UNDEFINED = 0;
    public static final int UI_MODE_NIGHT_YES = 32;
    public static final int UI_MODE_TYPE_APPLIANCE = 5;
    public static final int UI_MODE_TYPE_CAR = 3;
    public static final int UI_MODE_TYPE_DESK = 2;
    public static final int UI_MODE_TYPE_MASK = 15;
    public static final int UI_MODE_TYPE_NORMAL = 1;
    public static final int UI_MODE_TYPE_TELEVISION = 4;
    public static final int UI_MODE_TYPE_UNDEFINED = 0;
    public static final int UI_MODE_TYPE_VR_HEADSET = 7;
    public static final int UI_MODE_TYPE_WATCH = 6;
    public int colorMode;
    public int densityDpi;
    public float fontScale;
    public int fontWeightAdjustment;
    public int hardKeyboardHidden;
    public int keyboard;
    public int keyboardHidden;
    @Deprecated public java.util.Locale locale;
    public int mcc;
    public int mnc;
    public int navigation;
    public int navigationHidden;
    public int orientation;
    public int screenHeightDp;
    public int screenLayout;
    public int screenWidthDp;
    public int smallestScreenWidthDp;
    public int touchscreen;
    public int uiMode;
    private int mGrammaticalGender;
    public Configuration() {
        setToDefaults();
    }
    public Configuration(android.content.res.Configuration p0) {
        setTo(p0);
    }
    public int compareTo(android.content.res.Configuration p0) {
        throw new droiduin.NotImplemented("android.content.res.Configuration#compareTo(android.content.res.Configuration)");
    }
    public int describeContents() {
        throw new droiduin.NotImplemented("android.content.res.Configuration#describeContents()");
    }
    public int diff(android.content.res.Configuration p0) {
        throw new droiduin.NotImplemented("android.content.res.Configuration#diff(android.content.res.Configuration)");
    }
    public boolean equals(android.content.res.Configuration p0) {
        if (p0 == null) return false;
        if (p0 == this) return true;
        return fontScale == p0.fontScale && mcc == p0.mcc && mnc == p0.mnc
                && java.util.Objects.equals(locale, p0.locale)
                && touchscreen == p0.touchscreen && keyboard == p0.keyboard
                && keyboardHidden == p0.keyboardHidden
                && hardKeyboardHidden == p0.hardKeyboardHidden
                && navigation == p0.navigation && navigationHidden == p0.navigationHidden
                && orientation == p0.orientation && screenLayout == p0.screenLayout
                && colorMode == p0.colorMode && uiMode == p0.uiMode
                && screenWidthDp == p0.screenWidthDp && screenHeightDp == p0.screenHeightDp
                && smallestScreenWidthDp == p0.smallestScreenWidthDp
                && densityDpi == p0.densityDpi
                && fontWeightAdjustment == p0.fontWeightAdjustment
                && mGrammaticalGender == p0.mGrammaticalGender;
    }
    public static android.content.res.Configuration generateDelta(android.content.res.Configuration p0, android.content.res.Configuration p1) {
        throw new droiduin.NotImplemented("android.content.res.Configuration#generateDelta(android.content.res.Configuration,android.content.res.Configuration)");
    }
    public int getGrammaticalGender() {
        return mGrammaticalGender;
    }
    public int getLayoutDirection() {
        return (screenLayout & SCREENLAYOUT_LAYOUTDIR_MASK) == SCREENLAYOUT_LAYOUTDIR_RTL
                ? android.view.View.LAYOUT_DIRECTION_RTL : android.view.View.LAYOUT_DIRECTION_LTR;
    }
    public android.os.LocaleList getLocales() {
        throw new droiduin.NotImplemented("android.content.res.Configuration#getLocales()");
    }
    public boolean isLayoutSizeAtLeast(int p0) {
        int cur = screenLayout & SCREENLAYOUT_SIZE_MASK;
        if (cur == SCREENLAYOUT_SIZE_UNDEFINED) return false;
        return cur >= p0;
    }
    public boolean isNightModeActive() {
        return (uiMode & UI_MODE_NIGHT_MASK) == UI_MODE_NIGHT_YES;
    }
    public boolean isScreenHdr() {
        throw new droiduin.NotImplemented("android.content.res.Configuration#isScreenHdr()");
    }
    public boolean isScreenRound() {
        return (screenLayout & SCREENLAYOUT_ROUND_MASK) == SCREENLAYOUT_ROUND_YES;
    }
    public boolean isScreenWideColorGamut() {
        throw new droiduin.NotImplemented("android.content.res.Configuration#isScreenWideColorGamut()");
    }
    public static boolean needNewResources(int p0, int p1) {
        throw new droiduin.NotImplemented("android.content.res.Configuration#needNewResources(int,int)");
    }
    public void readFromParcel(android.os.Parcel p0) {
        throw new droiduin.NotImplemented("android.content.res.Configuration#readFromParcel(android.os.Parcel)");
    }
    public void setLayoutDirection(java.util.Locale p0) {
        // Droiduin: no ICU layout-direction data; right-to-left scripts only.
        int dir = SCREENLAYOUT_LAYOUTDIR_LTR;
        if (p0 != null) {
            String lang = p0.getLanguage();
            if (lang.equals("ar") || lang.equals("fa") || lang.equals("he") || lang.equals("iw")
                    || lang.equals("ur") || lang.equals("yi") || lang.equals("ps")) {
                dir = SCREENLAYOUT_LAYOUTDIR_RTL;
            }
        }
        screenLayout = (screenLayout & ~SCREENLAYOUT_LAYOUTDIR_MASK) | dir;
    }
    public void setLocale(java.util.Locale p0) {
        locale = p0;
        setLayoutDirection(p0);
    }
    public void setLocales(android.os.LocaleList p0) {
        throw new droiduin.NotImplemented("android.content.res.Configuration#setLocales(android.os.LocaleList)");
    }
    public void setTo(android.content.res.Configuration p0) {
        fontScale = p0.fontScale;
        mcc = p0.mcc;
        mnc = p0.mnc;
        locale = p0.locale;
        touchscreen = p0.touchscreen;
        keyboard = p0.keyboard;
        keyboardHidden = p0.keyboardHidden;
        hardKeyboardHidden = p0.hardKeyboardHidden;
        navigation = p0.navigation;
        navigationHidden = p0.navigationHidden;
        orientation = p0.orientation;
        screenLayout = p0.screenLayout;
        colorMode = p0.colorMode;
        uiMode = p0.uiMode;
        screenWidthDp = p0.screenWidthDp;
        screenHeightDp = p0.screenHeightDp;
        smallestScreenWidthDp = p0.smallestScreenWidthDp;
        densityDpi = p0.densityDpi;
        fontWeightAdjustment = p0.fontWeightAdjustment;
        mGrammaticalGender = p0.mGrammaticalGender;
    }
    public void setToDefaults() {
        fontScale = 1;
        mcc = mnc = 0;
        locale = null;
        touchscreen = TOUCHSCREEN_UNDEFINED;
        keyboard = KEYBOARD_UNDEFINED;
        keyboardHidden = KEYBOARDHIDDEN_UNDEFINED;
        hardKeyboardHidden = HARDKEYBOARDHIDDEN_UNDEFINED;
        navigation = NAVIGATION_UNDEFINED;
        navigationHidden = NAVIGATIONHIDDEN_UNDEFINED;
        orientation = ORIENTATION_UNDEFINED;
        screenLayout = SCREENLAYOUT_UNDEFINED;
        colorMode = COLOR_MODE_UNDEFINED;
        uiMode = UI_MODE_TYPE_UNDEFINED;
        screenWidthDp = SCREEN_WIDTH_DP_UNDEFINED;
        screenHeightDp = SCREEN_HEIGHT_DP_UNDEFINED;
        smallestScreenWidthDp = SMALLEST_SCREEN_WIDTH_DP_UNDEFINED;
        densityDpi = DENSITY_DPI_UNDEFINED;
        fontWeightAdjustment = FONT_WEIGHT_ADJUSTMENT_UNDEFINED;
        mGrammaticalGender = GRAMMATICAL_GENDER_NOT_SPECIFIED;
    }
    public int updateFrom(android.content.res.Configuration p0) {
        throw new droiduin.NotImplemented("android.content.res.Configuration#updateFrom(android.content.res.Configuration)");
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        throw new droiduin.NotImplemented("android.content.res.Configuration#writeToParcel(android.os.Parcel,int)");
    }

    @Override
    public boolean equals(Object that) {
        return that instanceof Configuration && equals((Configuration) that);
    }

    @Override
    public int hashCode() {
        return java.util.Objects.hash(fontScale, mcc, mnc, locale, touchscreen, keyboard,
                orientation, screenLayout, uiMode, screenWidthDp, screenHeightDp,
                smallestScreenWidthDp, densityDpi);
    }

    @Override
    public String toString() {
        return "{" + fontScale + " " + mcc + "mcc" + mnc + "mnc " + locale + " sw"
                + smallestScreenWidthDp + "dp w" + screenWidthDp + "dp h" + screenHeightDp
                + "dp " + densityDpi + "dpi lay=" + screenLayout + " ui=" + uiMode
                + " orien=" + orientation + "}";
    }
}
