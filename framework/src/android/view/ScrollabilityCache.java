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

// Derived from AOSP frameworks/base/core/java/android/view/View.java (ScrollabilityCache)
// @ android-15.0.0_r36

package android.view;

import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;
import android.graphics.Shader;
import android.view.animation.AnimationUtils;
import android.widget.ScrollBarDrawable;

/**
 * A view's scroll bar and fading edge state (AOSP's {@code View.ScrollabilityCache}), made when
 * the view first has scroll bars or fading edges: the fading edge length and its gradient
 * paint, the scroll bar drawable, its size and fade timing, and the fade state. As a Runnable
 * it starts the fade when the delay after the last scroll has passed. AOSP's keyframe
 * interpolator from opaque to transparent is linear, so the fade alpha is computed directly
 * ({@link #fadeAlpha}).
 */
final class ScrollabilityCache implements Runnable {
    /** Scroll bars are not visible. */
    static final int OFF = 0;
    /** Scroll bars are visible. */
    static final int ON = 1;
    /** Scroll bars are fading away. */
    static final int FADING = 2;

    boolean fadeScrollBars = true;
    int fadingEdgeLength;
    int scrollBarDefaultDelayBeforeFade;
    int scrollBarFadeDuration;
    int scrollBarSize;
    ScrollBarDrawable scrollBar;
    final View host;

    final Paint paint;
    final Matrix matrix;
    Shader shader;

    /** When fading starts ({@link AnimationUtils#currentAnimationTimeMillis}). */
    long fadeStartTime;
    /** When the running fade began. */
    private long mFadeBegan;
    int state = OFF;
    private int mLastColor;

    final Rect mScrollBarBounds = new Rect();

    ScrollabilityCache(ViewConfiguration configuration, View host) {
        fadingEdgeLength = configuration.getScaledFadingEdgeLength();
        scrollBarSize = configuration.getScaledScrollBarSize();
        scrollBarDefaultDelayBeforeFade = ViewConfiguration.getScrollDefaultDelay();
        scrollBarFadeDuration = ViewConfiguration.getScrollBarFadeDuration();

        paint = new Paint();
        matrix = new Matrix();
        // A height of 1, scaled by the matrix each time it is used.
        shader = new LinearGradient(0, 0, 0, 1, 0xFF000000, 0, Shader.TileMode.CLAMP);
        paint.setShader(shader);
        paint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_OUT));
        this.host = host;
    }

    /** The fading edges fade to {@code color} (a view's solid color), or out (0). */
    void setFadeColor(int color) {
        if (color != mLastColor) {
            mLastColor = color;
            if (color != 0) {
                shader = new LinearGradient(0, 0, 0, 1, color | 0xFF000000,
                        color & 0x00FFFFFF, Shader.TileMode.CLAMP);
                paint.setShader(shader);
                paint.setXfermode(null);
            } else {
                shader = new LinearGradient(0, 0, 0, 1, 0xFF000000, 0, Shader.TileMode.CLAMP);
                paint.setShader(shader);
                paint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_OUT));
            }
        }
    }

    /**
     * The scroll bars' alpha while {@link #FADING}: from 255 down to 0 over the fade duration,
     * or -1 once the fade is over.
     */
    int fadeAlpha() {
        final long t = AnimationUtils.currentAnimationTimeMillis() - mFadeBegan;
        if (t >= scrollBarFadeDuration) {
            return -1;
        }
        return Math.round(255f * (1f - Math.max(t, 0) / (float) scrollBarFadeDuration));
    }

    @Override
    public void run() {
        final long now = AnimationUtils.currentAnimationTimeMillis();
        if (now >= fadeStartTime) {
            mFadeBegan = now;
            state = FADING;
            host.invalidateInternal();
        }
    }
}
