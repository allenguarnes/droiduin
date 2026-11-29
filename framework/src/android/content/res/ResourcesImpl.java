/*
 * Copyright (C) 2016 The Android Open Source Project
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
// Derived from AOSP frameworks/base/core/java/android/content/res/ResourcesImpl.java @ android-15.0.0_r36
package android.content.res;

import android.graphics.drawable.Drawable;
import android.util.DisplayMetrics;

import java.lang.ref.WeakReference;
import java.util.HashMap;

/**
 * The hidden implementation behind {@link Resources} ({@code @hide} on Android): the
 * AssetManager, the display metrics and configuration it is set up for, and the drawable
 * cache. Several Resources can share one ({@code Resources.setImpl}), so a configuration
 * change applied through any of them reaches all. Apps reach it by reflection, under AOSP's
 * names: Facebook's FbResources takes over its base Resources' impl so it follows that
 * Resources' configuration. Not public API.
 */
@droiduin.Internal
public class ResourcesImpl {
    /** Not final as on AOSP: hot-fix libraries replace it by reflection. */
    AssetManager mAssets;
    private final DisplayMetrics mMetrics = new DisplayMetrics();
    private final Configuration mConfiguration = new Configuration();
    private final Object mAccessLock = new Object();

    /** Drawable states by theme key ("" for theme-independent) then id << 32 | density. */
    private final HashMap<String, HashMap<Long, WeakReference<Drawable.ConstantState>>>
            mDrawableCache = new HashMap<>();

    /** The locale list {@link #mSelectedLocale} was picked from (after the pick). */
    private android.os.LocaleList mSelectedFor;
    /** The language tag resources are matched against ({@link #selectLocale}). */
    private String mSelectedLocale;

    /** {@code assets} set up for {@code config} (merged into defaults) and {@code metrics}. */
    public ResourcesImpl(AssetManager assets, DisplayMetrics metrics, Configuration config) {
        mAssets = assets;
        mMetrics.setToDefaults();
        updateConfiguration(config, metrics);
    }

    public AssetManager getAssets() {
        return mAssets;
    }

    public DisplayMetrics getDisplayMetrics() {
        return mMetrics;
    }

    public Configuration getConfiguration() {
        return mConfiguration;
    }

    /**
     * As AOSP: {@code config}'s defined fields are merged in ({@code updateFrom}), so a partial
     * configuration (an app's {@code new Configuration()} with only a locale) keeps night
     * mode, font scale and the screen's fields. Of several locales, resources use the first
     * one the app has resources for (English counting as supported), which then heads the
     * configuration's list.
     */
    public void updateConfiguration(Configuration config, DisplayMetrics metrics) {
        synchronized (mAccessLock) {
            if (config != null) {
                mConfiguration.updateFrom(config);
                if (mConfiguration.getLocales().isEmpty()) {
                    mConfiguration.setLocales(android.os.LocaleList.getDefault());
                }
            }
            android.os.LocaleList locales = mConfiguration.getLocales();
            if (!locales.equals(mSelectedFor)) {
                mSelectedLocale = selectLocale(locales);
                mSelectedFor = mConfiguration.getLocales();
            }
            if (metrics != null) {
                mMetrics.setTo(metrics);
            }
            if (mConfiguration.densityDpi != Configuration.DENSITY_DPI_UNDEFINED) {
                mMetrics.densityDpi = mConfiguration.densityDpi;
                mMetrics.density = mConfiguration.densityDpi * DisplayMetrics.DENSITY_DEFAULT_SCALE;
            }
            mMetrics.scaledDensity = mMetrics.density
                    * (mConfiguration.fontScale != 0 ? mConfiguration.fontScale : 1.0f);
            mMetrics.fontScaleConverter =
                    FontScaleConverterFactory.forScale(mConfiguration.fontScale);
            mAssets.setConfiguration(mConfiguration, mMetrics, mSelectedLocale);
            android.graphics.Bitmap.setDefaultDensity(mMetrics.densityDpi);
            clearDrawableCache();
        }
    }

    /** The cached drawable state for {@code key} under {@code themeKey}; null if none. */
    Drawable.ConstantState cachedDrawable(String themeKey, long key) {
        synchronized (mDrawableCache) {
            HashMap<Long, WeakReference<Drawable.ConstantState>> m = mDrawableCache.get(themeKey);
            if (m == null) {
                return null;
            }
            WeakReference<Drawable.ConstantState> ref = m.get(key);
            Drawable.ConstantState cs = ref != null ? ref.get() : null;
            if (ref != null && cs == null) {
                m.remove(key);
            }
            return cs;
        }
    }

    /** Caches {@code cs} (weakly, as AOSP) for {@code key} under {@code themeKey}. */
    void cacheDrawable(String themeKey, long key, Drawable.ConstantState cs) {
        synchronized (mDrawableCache) {
            mDrawableCache.computeIfAbsent(themeKey, k -> new HashMap<>())
                    .put(key, new WeakReference<>(cs));
        }
    }

    void clearDrawableCache() {
        synchronized (mDrawableCache) {
            mDrawableCache.clear();
        }
    }

    /**
     * The tag of the first of {@code locales} the app's resources (else framework-res's)
     * support, English counting as supported; with one locale, that one. Moves the pick to the
     * head of the configuration's locales.
     */
    private String selectLocale(android.os.LocaleList locales) {
        if (locales.size() > 1) {
            String[] availableLocales = mAssets.getNonSystemLocales();
            if (android.os.LocaleList.isPseudoLocalesOnly(availableLocales)) {
                // No app defined locales, so grab the system locales.
                availableLocales = mAssets.getLocales();
                if (android.os.LocaleList.isPseudoLocalesOnly(availableLocales)) {
                    availableLocales = null;
                }
            }
            if (availableLocales != null) {
                final java.util.Locale bestLocale =
                        locales.getFirstMatchWithEnglishSupported(availableLocales);
                if (bestLocale != null) {
                    if (!bestLocale.equals(locales.get(0))) {
                        mConfiguration.setLocales(new android.os.LocaleList(bestLocale, locales));
                    }
                    return adjustLanguageTag(bestLocale.toLanguageTag());
                }
            }
        }
        return adjustLanguageTag(locales.get(0).toLanguageTag());
    }

    /**
     * {@code Locale.toLanguageTag} will transform the obsolete (and deprecated)
     * language codes "in", "ji" and "iw" to "id", "yi" and "he" respectively.
     *
     * All released versions of android prior to "L" used the deprecated language
     * tags, so we will need to support them for backwards compatibility.
     *
     * Note that this conversion needs to take place *after* the call to
     * {@code toLanguageTag} because that will convert all the deprecated codes to
     * the new ones, even if they're set manually.
     */
    static String adjustLanguageTag(String languageTag) {
        final int separator = languageTag.indexOf('-');
        final String language;
        final String remainder;

        if (separator == -1) {
            language = languageTag;
            remainder = "";
        } else {
            language = languageTag.substring(0, separator);
            remainder = languageTag.substring(separator);
        }

        // No need to convert to lower cases because the language in the return value of
        // Locale.toLanguageTag has been lower-cased.
        final String adjustedLanguage;
        switch(language) {
            case "id":
                adjustedLanguage = "in";
                break;
            case "yi":
                adjustedLanguage = "ji";
                break;
            case "he":
                adjustedLanguage = "iw";
                break;
            default:
                adjustedLanguage = language;
                break;
        }
        return adjustedLanguage + remainder;
    }
}
