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

// Derived from AOSP frameworks/base/core/java/android/text/TextPaint.java @ android-15.0.0_r36

package android.text;

import android.graphics.Paint;

/**
 * A {@link Paint} with the extra state text layouts and spans use: {@link TextLine} draws
 * {@link #bgColor} behind a run, shifts it by {@link #baselineShift}, and draws a custom
 * {@link #underlineColor} underline; spans read {@link #linkColor} and {@link #drawableState}.
 */
public class TextPaint extends Paint {
    /** Background color, 0 for none. */
    public int bgColor;
    public int baselineShift;
    public int linkColor;
    public int[] drawableState;
    public float density = 1.0f;
    /** Custom underline color, 0 for the text color. */
    public int underlineColor = 0;
    public float underlineThickness;

    public TextPaint() {
        super();
    }

    public TextPaint(int flags) {
        super(flags);
    }

    public TextPaint(Paint p) {
        super(p);
    }

    /** Copies all of {@code tp}, including the text-specific fields. */
    public void set(TextPaint tp) {
        super.set(tp);
        bgColor = tp.bgColor;
        baselineShift = tp.baselineShift;
        linkColor = tp.linkColor;
        drawableState = tp.drawableState;
        density = tp.density;
        underlineColor = tp.underlineColor;
        underlineThickness = tp.underlineThickness;
    }

    @Override
    public float getUnderlineThickness() {
        // The custom thickness counts only with a custom underline color.
        return underlineColor != 0 ? underlineThickness : super.getUnderlineThickness();
    }
}
