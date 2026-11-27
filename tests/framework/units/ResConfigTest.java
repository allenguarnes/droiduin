import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.content.res.FontScaleConverter;
import android.content.res.FontScaleConverterFactory;
import android.content.res.Resources;
import android.os.LocaleList;
import android.util.DisplayMetrics;
import android.util.TypedValue;

import com.android.internal.graphics.ColorUtils;

import droiduin.res.AppResources;

import java.util.Locale;

/**
 * Resources and configuration math as AOSP computes it: non-linear sp scaling, lStar color
 * modulation, the targetSdk default theme, locale matching and the window configuration
 * (screen dp rounding, screen layout, input, layout direction).
 */
public class ResConfigTest {
    static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError(what);
        }
    }

    static DisplayMetrics metrics(int densityDpi, int widthPx, int heightPx) {
        DisplayMetrics m = new DisplayMetrics();
        m.densityDpi = densityDpi;
        m.density = densityDpi * DisplayMetrics.DENSITY_DEFAULT_SCALE;
        m.scaledDensity = m.density;
        m.widthPixels = widthPx;
        m.heightPixels = heightPx;
        return m;
    }

    public static void main(String[] args) {
        // Font scale 1.3: AOSP's table (14sp -> 18.8dp), interpolated in between, and the
        // linear scaling from 30sp up; no converter below 1.05.
        DisplayMetrics m = metrics(320, 720, 1280);
        m.fontScaleConverter = FontScaleConverterFactory.forScale(1.3f);
        m.scaledDensity = m.density * 1.3f;
        check(m.fontScaleConverter != null, "converter at 1.3");
        check(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 14, m) == 18.8f * 2,
                "14sp at 1.3: " + TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 14, m));
        check(Math.abs(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 16, m) - 20.2f * 2)
                < 1e-4, "16sp at 1.3 interpolates 18.8..21.6");
        check(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 30, m) == 60f,
                "30sp at 1.3 stays 30dp");
        check(Math.abs(TypedValue.deriveDimension(TypedValue.COMPLEX_UNIT_SP, 37.6f, m) - 14f)
                < 1e-4, "px back to sp");
        check(FontScaleConverter.forScale(1.0f) == null
                && !FontScaleConverter.isNonLinearFontScalingActive(1.02f), "linear below 1.03 (key 104 - 0.01)");
        FontScaleConverter between = FontScaleConverter.forScale(1.25f);
        check(Math.abs(between.convertSpToDp(14) - 18.0f) < 1e-4,
                "1.25 halfway between the 1.2 and 1.3 tables: " + between.convertSpToDp(14));

        // lStar: the CIELAB lightness becomes the given L*, hue and alpha stay.
        int purple = 0x806750A4;
        ColorStateList light = ColorStateList.valueOf(purple).withLStar(90f);
        int c = light.getDefaultColor();
        double[] lab = new double[3];
        ColorUtils.colorToLAB(c | 0xFF000000, lab);
        check(Math.abs(lab[0] - 90) < 0.5, "L* 90: " + lab[0]);
        check(c >>> 24 == 0x80, "alpha kept");
        double[] base = new double[3];
        ColorUtils.colorToLAB(purple | 0xFF000000, base);
        check(Math.signum(lab[1]) == Math.signum(base[1])
                && Math.signum(lab[2]) == Math.signum(base[2]), "hue kept");

        // Default theme by targetSdk (AOSP Resources.selectDefaultTheme).
        check(Resources.selectDefaultTheme(0, 10) == android.R.style.Theme, "targetSdk 10");
        check(Resources.selectDefaultTheme(0, 13) == android.R.style.Theme_Holo, "targetSdk 13");
        check(Resources.selectDefaultTheme(0, 23) == android.R.style.Theme_DeviceDefault,
                "targetSdk 23");
        check(Resources.selectDefaultTheme(0, 35)
                == android.R.style.Theme_DeviceDefault_Light_DarkActionBar, "targetSdk 35");
        check(Resources.selectDefaultTheme(0x7f0f0001, 10) == 0x7f0f0001, "own theme");

        // Locale matching: language and likely script, English assumed supported.
        LocaleList list = LocaleList.forLanguageTags("tlh,de-DE,en-US");
        check(list.getFirstMatchWithEnglishSupported(new String[] {"de", "es"})
                .toLanguageTag().equals("de-DE"), "first supported");
        check(list.getFirstMatchWithEnglishSupported(new String[] {"es"})
                .toLanguageTag().equals("en-US"), "English supported");
        check(LocaleList.forLanguageTags("zh-TW,en").getFirstMatch(new String[] {"zh-CN"})
                .toLanguageTag().equals("zh-TW"), "no zh-Hans match falls back to the first");
        check(LocaleList.forLanguageTags("en,zh-TW").getFirstMatch(new String[] {"zh-Hant"})
                .toLanguageTag().equals("zh-TW"), "zh-TW is Hant");

        // Window configuration at density 1.2 (192 dpi): dp = (int) (px / density + 0.5f).
        Configuration w = AppResources.configuration(metrics(192, 720, 1100));
        check(w.screenWidthDp == 600 && w.screenHeightDp == 917 && w.smallestScreenWidthDp == 600,
                "dp at 1.2: " + w.screenWidthDp + "x" + w.screenHeightDp);
        check(w.densityDpi == 192 && w.orientation == Configuration.ORIENTATION_PORTRAIT,
                "density and orientation");
        // 213 dpi (scale 4/3): density 213/160, 960 px -> 721 dp.
        check(AppResources.configuration(metrics(213, 960, 1600)).screenWidthDp == 721,
                "dp at 213 dpi");
        int size = w.screenLayout & Configuration.SCREENLAYOUT_SIZE_MASK;
        check(size == Configuration.SCREENLAYOUT_SIZE_LARGE
                && (w.screenLayout & Configuration.SCREENLAYOUT_LONG_MASK)
                        == Configuration.SCREENLAYOUT_LONG_NO, "600x917dp: large, not long");
        Configuration small = AppResources.configuration(metrics(160, 300, 460));
        check((small.screenLayout & Configuration.SCREENLAYOUT_SIZE_MASK)
                == Configuration.SCREENLAYOUT_SIZE_SMALL
                && (small.screenLayout & Configuration.SCREENLAYOUT_LONG_MASK)
                        == Configuration.SCREENLAYOUT_LONG_NO, "small screens are never long");
        Configuration phone = AppResources.configuration(metrics(420, 1080, 2340));
        check((phone.screenLayout & 0xff) == (Configuration.SCREENLAYOUT_SIZE_NORMAL
                | Configuration.SCREENLAYOUT_LONG_YES | Configuration.SCREENLAYOUT_LAYOUTDIR_LTR)
                && (phone.screenLayout & 0x10000000) != 0, "phone layout: normal, long, compat");
        check(phone.keyboard == Configuration.KEYBOARD_NOKEYS
                && phone.keyboardHidden == Configuration.KEYBOARDHIDDEN_NO
                && phone.hardKeyboardHidden == Configuration.HARDKEYBOARDHIDDEN_YES
                && phone.navigation == Configuration.NAVIGATION_NONAV
                && phone.navigationHidden == Configuration.NAVIGATIONHIDDEN_YES
                && phone.touchscreen == Configuration.TOUCHSCREEN_FINGER, "phone input");

        // Layout direction from the locale's (likely) script.
        Configuration dir = new Configuration();
        String[][] cases = {
            {"ar", "rtl"}, {"fa-IR", "rtl"}, {"he", "rtl"}, {"ur", "rtl"}, {"ckb", "rtl"},
            {"az-Arab", "rtl"}, {"en-US", "ltr"}, {"uz-Latn", "ltr"}, {"und", "ltr"},
        };
        for (String[] k : cases) {
            dir.setLocale(Locale.forLanguageTag(k[0]));
            int want = k[1].equals("rtl") ? Configuration.SCREENLAYOUT_LAYOUTDIR_RTL
                    : Configuration.SCREENLAYOUT_LAYOUTDIR_LTR;
            check((dir.screenLayout & Configuration.SCREENLAYOUT_LAYOUTDIR_MASK) == want,
                    "layout direction of " + k[0]);
        }
        System.out.println("ok: ResConfigTest");
    }
}
