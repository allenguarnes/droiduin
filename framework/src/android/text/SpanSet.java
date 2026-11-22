/*
 * Copyright (C) 2012 The Android Open Source Project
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

// Derived from AOSP frameworks/base/core/java/android/text/SpanSet.java @ android-15.0.0_r36

package android.text;

import java.lang.reflect.Array;
import java.util.Arrays;

/**
 * A cached set of spans: the result of {@link Spanned#getSpans(int, int, Class)} without empty
 * spans, with faster {@link Spanned#nextSpanTransition(int, int, Class)}. Arrays grow and are
 * reused; a query without matches allocates nothing.
 */
final class SpanSet<E> {
    private final Class<? extends E> classType;

    int numberOfSpans;
    E[] spans;
    int[] spanStarts;
    int[] spanEnds;

    SpanSet(Class<? extends E> type) {
        classType = type;
    }

    @SuppressWarnings("unchecked")
    void init(Spanned spanned, int start, int limit) {
        final E[] allSpans = spanned.getSpans(start, limit, classType);
        final int length = allSpans.length;
        if (length > 0 && (spans == null || spans.length < length)) {
            spans = (E[]) Array.newInstance(classType, length);
            spanStarts = new int[length];
            spanEnds = new int[length];
        }
        int prevNumberOfSpans = numberOfSpans;
        numberOfSpans = 0;
        for (int i = 0; i < length; i++) {
            final E span = allSpans[i];
            final int spanStart = spanned.getSpanStart(span);
            final int spanEnd = spanned.getSpanEnd(span);
            if (spanStart == spanEnd) {
                continue;
            }
            spans[numberOfSpans] = span;
            spanStarts[numberOfSpans] = spanStart;
            spanEnds[numberOfSpans] = spanEnd;
            numberOfSpans++;
        }
        if (numberOfSpans < prevNumberOfSpans) {
            Arrays.fill(spans, numberOfSpans, prevNumberOfSpans, null);
        }
    }

    /** Whether any span intersects {@code [start, end)}; {@code end > start}. */
    boolean hasSpansIntersecting(int start, int end) {
        for (int i = 0; i < numberOfSpans; i++) {
            if (spanStarts[i] >= end || spanEnds[i] <= start) {
                continue;
            }
            return true;
        }
        return false;
    }

    /** Like {@link Spanned#nextSpanTransition(int, int, Class)}. */
    int getNextTransition(int start, int limit) {
        for (int i = 0; i < numberOfSpans; i++) {
            final int spanStart = spanStarts[i];
            final int spanEnd = spanEnds[i];
            if (spanStart > start && spanStart < limit) {
                limit = spanStart;
            }
            if (spanEnd > start && spanEnd < limit) {
                limit = spanEnd;
            }
        }
        return limit;
    }

    /** Drops the span references. */
    void recycle() {
        if (spans != null) {
            Arrays.fill(spans, 0, numberOfSpans, null);
        }
        numberOfSpans = 0;
    }
}
