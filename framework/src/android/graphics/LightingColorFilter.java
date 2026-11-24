/*
 * Copyright (C) 2007 The Android Open Source Project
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
// Derived from AOSP frameworks/base/graphics/java/android/graphics/LightingColorFilter.java @ android-15.0.0_r36

package android.graphics;

import droiduin.graphics.DisplayList;

/**
 * Multiplies the RGB channels by one color and adds a second color, alpha unchanged. Replayed
 * as the color matrix Skia's lighting filter is (kind 2).
 */
public class LightingColorFilter extends ColorFilter {
    private int mMul;
    private int mAdd;

    public LightingColorFilter(int mul, int add) {
        mMul = mul;
        mAdd = add;
    }

    public int getColorMultiply() {
        return mMul;
    }

    public int getColorAdd() {
        return mAdd;
    }

    @Override
    void write(DisplayList dl) {
        dl.ensure(84);
        dl.i(2);
        for (int c = 0; c < 4; c++) {
            for (int col = 0; col < 5; col++) {
                float v = 0;
                if (c == 3) {
                    v = col == 3 ? 1 : 0;
                } else if (col == c) {
                    v = ((mMul >> (16 - 8 * c)) & 0xFF) / 255f;
                } else if (col == 4) {
                    v = (mAdd >> (16 - 8 * c)) & 0xFF;
                }
                dl.f(v);
            }
        }
    }
}
