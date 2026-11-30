/*
 * Copyright (C) 2011 The Android Open Source Project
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

// Derived from AOSP frameworks/base/core/java/android/view/textservice/SpellCheckerSession.java
// @ android-15.0.0_r36

package android.view.textservice;

import android.os.Bundle;

import java.util.Locale;

/**
 * A session to a spell checker service. Sessions come only from a spell checker
 * ({@link TextServicesManager}), and there is none here, so only the session parameters are
 * implemented.
 */
public class SpellCheckerSession {
    public static final String SERVICE_META_DATA = "android.view.textservice.scs";
    SpellCheckerSession() {
    }
    public void cancel() {
        throw new droiduin.NotImplemented("android.view.textservice.SpellCheckerSession#cancel()");
    }
    public void close() {
        throw new droiduin.NotImplemented("android.view.textservice.SpellCheckerSession#close()");
    }
    public void getSentenceSuggestions(android.view.textservice.TextInfo[] p0, int p1) {
        throw new droiduin.NotImplemented("android.view.textservice.SpellCheckerSession#getSentenceSuggestions(android.view.textservice.TextInfo[],int)");
    }
    public android.view.textservice.SpellCheckerInfo getSpellChecker() {
        throw new droiduin.NotImplemented("android.view.textservice.SpellCheckerSession#getSpellChecker()");
    }
    @Deprecated public void getSuggestions(android.view.textservice.TextInfo p0, int p1) {
        throw new droiduin.NotImplemented("android.view.textservice.SpellCheckerSession#getSuggestions(android.view.textservice.TextInfo,int)");
    }
    @Deprecated public void getSuggestions(android.view.textservice.TextInfo[] p0, int p1, boolean p2) {
        throw new droiduin.NotImplemented("android.view.textservice.SpellCheckerSession#getSuggestions(android.view.textservice.TextInfo[],int,boolean)");
    }
    public boolean isSessionDisconnected() {
        throw new droiduin.NotImplemented("android.view.textservice.SpellCheckerSession#isSessionDisconnected()");
    }
    public static interface SpellCheckerSessionListener {
        public void onGetSentenceSuggestions(android.view.textservice.SentenceSuggestionsInfo[] p0);
        public void onGetSuggestions(android.view.textservice.SuggestionsInfo[] p0);
    }
    /** Parameters used to create a {@link SpellCheckerSession}. */
    public static class SpellCheckerSessionParams {
        private final Locale mLocale;
        private final boolean mShouldReferToSpellCheckerLanguageSettings;
        private final int mSupportedAttributes;
        private final Bundle mExtras;

        private SpellCheckerSessionParams(Locale locale,
                boolean referToSpellCheckerLanguageSettings, int supportedAttributes,
                Bundle extras) {
            mLocale = locale;
            mShouldReferToSpellCheckerLanguageSettings = referToSpellCheckerLanguageSettings;
            mSupportedAttributes = supportedAttributes;
            mExtras = extras;
        }

        /**
         * Returns the locale in which the spell checker should operate.
         *
         * @see android.service.textservice.SpellCheckerService.Session#getLocale()
         */
        public Locale getLocale() {
            return mLocale;
        }

        /**
         * Returns true if the user's spell checker language settings should be used to determine
         * the spell checker locale.
         */
        public boolean shouldReferToSpellCheckerLanguageSettings() {
            return mShouldReferToSpellCheckerLanguageSettings;
        }

        /**
         * Returns a bitmask of {@link SuggestionsInfo} attributes that the spell checker can set
         * in {@link SuggestionsInfo} it returns.
         *
         * @see android.service.textservice.SpellCheckerService.Session#getSupportedAttributes()
         */
        public int getSupportedAttributes() {
            return mSupportedAttributes;
        }

        /**
         * Returns a bundle containing extra parameters for the spell checker.
         *
         * <p>This bundle can be used to pass implementation-specific parameters to the
         * {@link android.service.textservice.SpellCheckerService} implementation.
         *
         * @see android.service.textservice.SpellCheckerService.Session#getBundle()
         */
        public Bundle getExtras() {
            return mExtras;
        }

        /** Builder of {@link SpellCheckerSessionParams}. */
        public static final class Builder {
            private Locale mLocale;
            private boolean mShouldReferToSpellCheckerLanguageSettings = false;
            private int mSupportedAttributes = 0;
            private Bundle mExtras = Bundle.EMPTY;

            /** Constructs a {@code Builder}. */
            public Builder() {
            }

            /**
             * Returns constructed {@link SpellCheckerSession} instance.
             *
             * <p>Before calling this method, either {@link #setLocale(Locale)} should be called
             * with a non-null locale or
             * {@link #setShouldReferToSpellCheckerLanguageSettings(boolean)} should be called with
             * {@code true}.
             */
            public SpellCheckerSessionParams build() {
                if (mLocale == null && !mShouldReferToSpellCheckerLanguageSettings) {
                    throw new IllegalArgumentException("mLocale should not be null if "
                            + " mShouldReferToSpellCheckerLanguageSettings is false.");
                }
                return new SpellCheckerSessionParams(mLocale,
                        mShouldReferToSpellCheckerLanguageSettings, mSupportedAttributes, mExtras);
            }

            /**
             * Sets the locale in which the spell checker should operate.
             *
             * @see android.service.textservice.SpellCheckerService.Session#getLocale()
             */
            public Builder setLocale(Locale locale) {
                mLocale = locale;
                return this;
            }

            /**
             * Sets whether or not the user's spell checker language settings should be used to
             * determine spell checker locale.
             *
             * <p>If {@code shouldReferToSpellCheckerLanguageSettings} is true, the exact way of
             * determining spell checker locale differs based on {@code locale} specified in
             * {@link #setLocale(Locale)}.
             * If {@code shouldReferToSpellCheckerLanguageSettings} is true and {@code locale} is
             * null, the locale specified in Settings will be used. If
             * {@code shouldReferToSpellCheckerLanguageSettings} is true and {@code locale} is not
             * null, {@link SpellCheckerSession} can be created only when the locale specified in
             * Settings is the same as {@code locale}. Exceptionally, if
             * {@code shouldReferToSpellCheckerLanguageSettings} is true and {@code locale} is
             * language only (e.g. "en"), the specified locale in Settings (e.g. "en_US") will be
             * used.
             *
             * @see #setLocale(Locale)
             */
            public Builder setShouldReferToSpellCheckerLanguageSettings(
                    boolean shouldReferToSpellCheckerLanguageSettings) {
                mShouldReferToSpellCheckerLanguageSettings =
                        shouldReferToSpellCheckerLanguageSettings;
                return this;
            }

            /**
             * Sets a bitmask of {@link SuggestionsInfo} attributes that the spell checker can set
             * in {@link SuggestionsInfo} it returns.
             *
             * @see android.service.textservice.SpellCheckerService.Session#getSupportedAttributes()
             */
            public Builder setSupportedAttributes(
                    int supportedAttributes) {
                mSupportedAttributes = supportedAttributes;
                return this;
            }

            /**
             * Sets a bundle containing extra parameters for the spell checker.
             *
             * <p>This bundle can be used to pass implementation-specific parameters to the
             * {@link android.service.textservice.SpellCheckerService} implementation.
             *
             * @see android.service.textservice.SpellCheckerService.Session#getBundle()
             */
            public Builder setExtras(Bundle extras) {
                mExtras = extras;
                return this;
            }
        }
    }
}
