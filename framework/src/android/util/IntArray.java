/*
 * Copyright (C) 2014 The Android Open Source Project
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
// Derived from AOSP frameworks/base/core/java/android/util/IntArray.java @ android-15.0.0_r36
package android.util;

import java.util.Arrays;

/** A growable array of ints ({@code @hide} on Android); the subset framework widgets use. */
@droiduin.Internal
public class IntArray {
    private int[] mValues = new int[10];
    private int mSize;

    public IntArray() {}

    /** Appends {@code value}. */
    public void add(int value) {
        if (mSize == mValues.length) {
            mValues = Arrays.copyOf(mValues, mSize * 2);
        }
        mValues[mSize++] = value;
    }

    public int get(int index) {
        if (index >= mSize) {
            throw new ArrayIndexOutOfBoundsException(index);
        }
        return mValues[index];
    }

    public int size() {
        return mSize;
    }

    public void clear() {
        mSize = 0;
    }

    public int[] toArray() {
        return Arrays.copyOf(mValues, mSize);
    }
}
