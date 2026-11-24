/*
 * Copyright (C) 2022 The Android Open Source Project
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

// Derived from AOSP frameworks/base/core/java/android/text/Highlights.java @ android-15.0.0_r36

package android.text;

import android.graphics.Paint;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/** Text ranges drawn with a paint behind the text (TextView.setHighlights). */
public class Highlights {
    private final List<Paint> mPaints;
    private final List<int[]> mRanges;

    private Highlights(List<Paint> paints, List<int[]> ranges) {
        mPaints = paints;
        mRanges = ranges;
    }

    public int getSize() {
        return mPaints.size();
    }

    public Paint getPaint(int index) {
        return mPaints.get(index);
    }

    /** The flattened {start, end, start, end, ...} ranges drawn with {@link #getPaint}. */
    public int[] getRanges(int index) {
        return mRanges.get(index);
    }

    public static final class Builder {
        private final List<Paint> mPaints = new ArrayList<>();
        private final List<int[]> mRanges = new ArrayList<>();

        public Builder() {
        }

        public Builder addRange(Paint paint, int start, int end) {
            if (start > end) {
                throw new IllegalArgumentException("start must not be larger than end: "
                        + start + ", " + end);
            }
            Objects.requireNonNull(paint);
            mPaints.add(paint);
            mRanges.add(new int[] {start, end});
            return this;
        }

        public Builder addRanges(Paint paint, int... ranges) {
            if (ranges.length % 2 == 1) {
                throw new IllegalArgumentException(
                        "Flatten ranges must have even numbered elements");
            }
            for (int j = 0; j < ranges.length / 2; ++j) {
                if (ranges[j * 2] > ranges[j * 2 + 1]) {
                    throw new IllegalArgumentException(
                            "Reverse range found in the flatten range: "
                                    + Arrays.toString(ranges));
                }
            }
            Objects.requireNonNull(paint);
            mPaints.add(paint);
            mRanges.add(ranges);
            return this;
        }

        public Highlights build() {
            return new Highlights(mPaints, mRanges);
        }
    }
}
