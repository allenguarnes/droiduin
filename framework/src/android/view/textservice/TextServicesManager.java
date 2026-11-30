/*
 * Copyright (C) 2011 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License"); you may not
 * use this file except in compliance with the License. You may obtain a copy of
 * the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS, WITHOUT
 * WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied. See the
 * License for the specific language governing permissions and limitations under
 * the License.
 */


// Derived from AOSP frameworks/base/core/java/android/view/textservice/TextServicesManager.java
// and services/core/java/com/android/server/textservices/TextServicesManagerService.java
// @ android-15.0.0_r36

package android.view.textservice;

import android.os.Bundle;
import android.view.textservice.SpellCheckerSession.SpellCheckerSessionListener;
import android.view.textservice.SpellCheckerSession.SpellCheckerSessionParams;

import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.Executor;

/**
 * System API to the overall text services, which arbitrates interaction between applications
 * and text services.
 *
 * <p>No spell checker service is installed here, so the service answers as AOSP's does
 * without one: spell checking stays enabled in settings ({@code spell_checker_enabled}
 * defaults to on), no spell checker is enabled or current, and no session can be made.
 */
public final class TextServicesManager {
    private static final TextServicesManager INSTANCE = new TextServicesManager();

    private TextServicesManager() {
    }

    @droiduin.Internal
    public static TextServicesManager get() {
        return INSTANCE;
    }

    /**
     * Get a spell checker session from the spell checker.
     *
     * @param bundle A bundle to pass to the spell checker.
     * @param locale The locale for the spell checker.
     * @param listener A spell checker session lister for getting results from the spell checker.
     * @param referToSpellCheckerLanguageSettings If true, the session for one of enabled
     *                                            languages in settings will be returned.
     * @return a spell checker session of the spell checker
     */
    public SpellCheckerSession newSpellCheckerSession(Bundle bundle, Locale locale,
            SpellCheckerSessionListener listener, boolean referToSpellCheckerLanguageSettings) {
        // AOSP builds SpellCheckerSessionParams here, which checks the locale the same way.
        if (locale == null && !referToSpellCheckerLanguageSettings) {
            throw new IllegalArgumentException("mLocale should not be null if "
                    + " mShouldReferToSpellCheckerLanguageSettings is false.");
        }
        Objects.requireNonNull(listener);
        // No current spell checker, so AOSP has no session to make.
        return null;
    }

    /**
     * Get a spell checker session from the spell checker.
     *
     * @param params The parameters passed to the spell checker.
     * @param executor The executor on which {@code listener} will be called back.
     * @param listener A spell checker session lister for getting results from a spell checker.
     * @return The spell checker session of the spell checker.
     */
    public SpellCheckerSession newSpellCheckerSession(SpellCheckerSessionParams params,
            Executor executor, SpellCheckerSessionListener listener) {
        Objects.requireNonNull(executor);
        Objects.requireNonNull(listener);
        Locale locale = params.getLocale();
        if (!params.shouldReferToSpellCheckerLanguageSettings() && locale == null) {
            throw new IllegalArgumentException("Locale should not be null if you don't refer"
                    + " settings.");
        }
        // No current spell checker, so AOSP has no session to make.
        return null;
    }

    /**
     * Retrieve the list of currently enabled spell checkers.
     *
     * @return The list of currently enabled spell checkers.
     */
    public List<SpellCheckerInfo> getEnabledSpellCheckerInfos() {
        return Collections.emptyList();
    }

    /**
     * Retrieve the currently active spell checker, or null if there is none.
     *
     * @return The current active spell checker info.
     */
    public SpellCheckerInfo getCurrentSpellCheckerInfo() {
        return null;
    }

    /**
     * Return whether the spell checker is enabled or not.
     *
     * @return {@code true} if spell checker is enabled, {@code false} otherwise.
     */
    public boolean isSpellCheckerEnabled() {
        return true;
    }
}
