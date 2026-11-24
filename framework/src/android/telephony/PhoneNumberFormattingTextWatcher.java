/*
 * Copyright (C) 2008 The Android Open Source Project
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
// Derived from AOSP frameworks/base/telephony/java/android/telephony/PhoneNumberFormattingTextWatcher.java @ android-15.0.0_r36

package android.telephony;

import android.text.Editable;
import android.text.TextWatcher;
import android.text.style.TtsSpan;

import java.util.Locale;

/**
 * Formats a phone number as the user types it. AOSP formats with libphonenumber's
 * AsYouTypeFormatter, which is not available here: this uses AOSP's own formatters instead
 * ({@link PhoneNumberUtils#formatNumber(Editable, int)}: NANP and Japanese numbers; other
 * countries' numbers stay as typed, without dashes). As AOSP's, it stops formatting once the
 * user types or deletes a separator, until the text is cleared.
 */
@Deprecated
public class PhoneNumberFormattingTextWatcher implements TextWatcher {

    private boolean mSelfChange = false;

    private boolean mStopFormatting;

    private final int mFormatType;

    @Deprecated
    public PhoneNumberFormattingTextWatcher() {
        this(Locale.getDefault().getCountry());
    }

    @Deprecated
    public PhoneNumberFormattingTextWatcher(String countryCode) {
        if (countryCode == null) throw new IllegalArgumentException();
        mFormatType = PhoneNumberUtils.getFormatTypeFromCountryCode(countryCode);
    }

    @Override
    @Deprecated
    public void beforeTextChanged(CharSequence s, int start, int count,
            int after) {
        if (mSelfChange || mStopFormatting) {
            return;
        }
        // If the user manually deleted any non-dialable characters, stop formatting
        if (count > 0 && hasSeparator(s, start, count)) {
            stopFormatting();
        }
    }

    @Override
    @Deprecated
    public void onTextChanged(CharSequence s, int start, int before, int count) {
        if (mSelfChange || mStopFormatting) {
            return;
        }
        // If the user inserted any non-dialable characters, stop formatting
        if (count > 0 && hasSeparator(s, start, count)) {
            stopFormatting();
        }
    }

    @Override
    @Deprecated
    public synchronized void afterTextChanged(Editable s) {
        if (mStopFormatting) {
            // Restart the formatting when all texts were clear.
            mStopFormatting = !(s.length() == 0);
            return;
        }
        if (mSelfChange) {
            // Ignore the change caused by the formatting.
            return;
        }
        mSelfChange = true;
        PhoneNumberUtils.formatNumber(s, mFormatType);
        mSelfChange = false;

        //remove previous TTS spans
        TtsSpan[] ttsSpans = s.getSpans(0, s.length(), TtsSpan.class);
        for (TtsSpan ttsSpan : ttsSpans) {
            s.removeSpan(ttsSpan);
        }

        PhoneNumberUtils.ttsSpanAsPhoneNumber(s, 0, s.length());
    }

    private void stopFormatting() {
        mStopFormatting = true;
    }

    private boolean hasSeparator(final CharSequence s, final int start, final int count) {
        for (int i = start; i < start + count; i++) {
            char c = s.charAt(i);
            if (!PhoneNumberUtils.isNonSeparator(c)) {
                return true;
            }
        }
        return false;
    }
}
