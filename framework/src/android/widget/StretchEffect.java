/*
 * Copyright (C) 2021 The Android Open Source Project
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

// Derived from AOSP frameworks/base/libs/hwui/effects/StretchEffect.cpp and StretchEffect.h @ android-15.0.0_r36

package android.widget;

import android.graphics.RenderEffect;
import android.graphics.RuntimeShader;

/**
 * hwui's {@code StretchEffect}: the Android 12+ overscroll stretch of a render node's content,
 * collected from the {@link EdgeEffect}s drawn while the node records ({@link #stretch}, hwui's
 * {@code RenderNode.stretch} merging into the node's effect) and drawn through hwui's stretch
 * shader ({@link #renderEffect}). Package-private: views here draw without their own render
 * node, so the views that show a stretch ({@link AbsListView}) keep one of these, record their
 * content into a node of their own and give it this effect.
 */
final class StretchEffect {
    private static final String STRETCH_SHADER = """
            uniform shader uContentTexture;

            // multiplier to apply to scale effect
            uniform float uMaxStretchIntensity;

            // Maximum percentage to stretch beyond bounds  of target
            uniform float uStretchAffectedDistX;
            uniform float uStretchAffectedDistY;

            // Distance stretched as a function of the normalized overscroll times
            // scale intensity
            uniform float uDistanceStretchedX;
            uniform float uDistanceStretchedY;
            uniform float uInverseDistanceStretchedX;
            uniform float uInverseDistanceStretchedY;
            uniform float uDistDiffX;

            // Difference between the peak stretch amount and overscroll amount normalized
            uniform float uDistDiffY;

            // Horizontal offset represented as a ratio of pixels divided by the target width
            uniform float uScrollX;
            // Vertical offset represented as a ratio of pixels divided by the target height
            uniform float uScrollY;

            // Normalized overscroll amount in the horizontal direction
            uniform float uOverscrollX;

            // Normalized overscroll amount in the vertical direction
            uniform float uOverscrollY;
            uniform float viewportWidth; // target height in pixels
            uniform float viewportHeight; // target width in pixels

            // uInterpolationStrength is the intensity of the interpolation.
            // if uInterpolationStrength is 0, then the stretch is constant for all the
            // uStretchAffectedDist. if uInterpolationStrength is 1, then stretch intensity
            // is interpolated based on the pixel position in the uStretchAffectedDist area;
            // The closer we are from the scroll anchor point, the more it stretches,
            // and the other way around.
            uniform float uInterpolationStrength;

            float easeIn(float t, float d) {
                return t * d;
            }

            float computeOverscrollStart(
                float inPos,
                float overscroll,
                float uStretchAffectedDist,
                float uInverseStretchAffectedDist,
                float distanceStretched,
                float interpolationStrength
            ) {
                float offsetPos = uStretchAffectedDist - inPos;
                float posBasedVariation = mix(
                        1. ,easeIn(offsetPos, uInverseStretchAffectedDist), interpolationStrength);
                float stretchIntensity = overscroll * posBasedVariation;
                return distanceStretched - (offsetPos / (1. + stretchIntensity));
            }

            float computeOverscrollEnd(
                float inPos,
                float overscroll,
                float reverseStretchDist,
                float uStretchAffectedDist,
                float uInverseStretchAffectedDist,
                float distanceStretched,
                float interpolationStrength,
                float viewportDimension
            ) {
                float offsetPos = inPos - reverseStretchDist;
                float posBasedVariation = mix(
                        1. ,easeIn(offsetPos, uInverseStretchAffectedDist), interpolationStrength);
                float stretchIntensity = (-overscroll) * posBasedVariation;
                return viewportDimension - (distanceStretched - (offsetPos / (1. + stretchIntensity)));
            }

            // Prefer usage of return values over out parameters as it enables
            // SKSL to properly inline method calls and works around potential GPU
            // driver issues on Wembly. See b/182566543 for details
            float computeOverscroll(
                float inPos,
                float overscroll,
                float uStretchAffectedDist,
                float uInverseStretchAffectedDist,
                float distanceStretched,
                float distanceDiff,
                float interpolationStrength,
                float viewportDimension
            ) {
              if (overscroll > 0) {
                if (inPos <= uStretchAffectedDist) {
                    return computeOverscrollStart(
                      inPos,
                      overscroll,
                      uStretchAffectedDist,
                      uInverseStretchAffectedDist,
                      distanceStretched,
                      interpolationStrength
                    );
                } else {
                    return distanceDiff + inPos;
                }
              } else if (overscroll < 0) {
                float stretchAffectedDist = viewportDimension - uStretchAffectedDist;
                if (inPos >= stretchAffectedDist) {
                    return computeOverscrollEnd(
                      inPos,
                      overscroll,
                      stretchAffectedDist,
                      uStretchAffectedDist,
                      uInverseStretchAffectedDist,
                      distanceStretched,
                      interpolationStrength,
                      viewportDimension
                    );
                } else {
                    return -distanceDiff + inPos;
                }
              } else {
                return inPos;
              }
            }

            vec4 main(vec2 coord) {
                float inU = coord.x;
                float inV = coord.y;
                float outU;
                float outV;

                inU += uScrollX;
                inV += uScrollY;
                outU = computeOverscroll(
                    inU,
                    uOverscrollX,
                    uStretchAffectedDistX,
                    uInverseDistanceStretchedX,
                    uDistanceStretchedX,
                    uDistDiffX,
                    uInterpolationStrength,
                    viewportWidth
                );
                outV = computeOverscroll(
                    inV,
                    uOverscrollY,
                    uStretchAffectedDistY,
                    uInverseDistanceStretchedY,
                    uDistanceStretchedY,
                    uDistDiffY,
                    uInterpolationStrength,
                    viewportHeight
                );
                coord.x = outU;
                coord.y = outV;
                return uContentTexture.eval(coord);
            }""";

    private static final float INTERPOLATION_STRENGTH_VALUE = 0.7f;
    private static final String CONTENT_TEXTURE = "uContentTexture";

    // The epsilon for StretchEffect is less than in MathUtils because
    // the range is 0-1 for an entire screen and should be significantly
    // less than 1 pixel for a smooth stretch animation.
    // This should be good for 1/25,000 of a screen and should be good for
    // screens with less than ~8000 pixels in one dimension with only 1/4 pixel
    // cut-off.
    private static final float NON_ZERO_EPSILON = 0.00004f;

    /** Compiled once, on the first stretch shown. */
    private static RuntimeShader sShader;

    private float mStretchDirectionX;
    private float mStretchDirectionY;
    private float mMaxStretchAmountX;
    private float mMaxStretchAmountY;

    private static boolean isZero(float value) {
        return Math.abs(value) <= NON_ZERO_EPSILON;
    }

    boolean isEmpty() {
        return isZero(mStretchDirectionX) && isZero(mStretchDirectionY);
    }

    void setEmpty() {
        mStretchDirectionX = mStretchDirectionY = 0;
        mMaxStretchAmountX = mMaxStretchAmountY = 0;
    }

    /** hwui {@code RenderNode::stretch} → {@code StretchEffect::mergeWith}. */
    void stretch(float vecX, float vecY, float maxStretchAmountX, float maxStretchAmountY) {
        if (isZero(vecX) && isZero(vecY)) {
            return;
        }
        if (isEmpty()) {
            mStretchDirectionX = vecX;
            mStretchDirectionY = vecY;
            mMaxStretchAmountX = maxStretchAmountX;
            mMaxStretchAmountY = maxStretchAmountY;
            return;
        }
        mStretchDirectionX += vecX;
        mStretchDirectionY += vecY;
        if (isEmpty()) {
            setEmpty();
            return;
        }
        mMaxStretchAmountX = Math.max(mMaxStretchAmountX, maxStretchAmountX);
        mMaxStretchAmountY = Math.max(mMaxStretchAmountY, maxStretchAmountY);
    }

    /**
     * {@code StretchEffect::getShader} as an image filter over a node of {@code width} x
     * {@code height} (the node's content is the shader's {@code uContentTexture}).
     */
    RenderEffect renderEffect(float width, float height) {
        float normOverScrollDistX = mStretchDirectionX;
        float normOverScrollDistY = mStretchDirectionY;
        float distanceStretchedX = width / (1 + Math.abs(normOverScrollDistX));
        float distanceStretchedY = height / (1 + Math.abs(normOverScrollDistY));
        float inverseDistanceStretchedX = 1.f / width;
        float inverseDistanceStretchedY = 1.f / height;
        float diffX = distanceStretchedX - width;
        float diffY = distanceStretchedY - height;

        RuntimeShader s = sShader;
        if (s == null) {
            s = sShader = new RuntimeShader(STRETCH_SHADER);
        }
        s.setFloatUniform("uInterpolationStrength", INTERPOLATION_STRENGTH_VALUE);
        s.setFloatUniform("uStretchAffectedDistX", width);
        s.setFloatUniform("uStretchAffectedDistY", height);
        s.setFloatUniform("uDistanceStretchedX", distanceStretchedX);
        s.setFloatUniform("uDistanceStretchedY", distanceStretchedY);
        s.setFloatUniform("uInverseDistanceStretchedX", inverseDistanceStretchedX);
        s.setFloatUniform("uInverseDistanceStretchedY", inverseDistanceStretchedY);
        s.setFloatUniform("uDistDiffX", diffX);
        s.setFloatUniform("uDistDiffY", diffY);
        s.setFloatUniform("uOverscrollX", normOverScrollDistX);
        s.setFloatUniform("uOverscrollY", normOverScrollDistY);
        s.setFloatUniform("uScrollX", 0);
        s.setFloatUniform("uScrollY", 0);
        s.setFloatUniform("viewportWidth", width);
        s.setFloatUniform("viewportHeight", height);
        // The record takes the uniforms as they are now (RuntimeShader#effectRecord).
        return RenderEffect.createRuntimeShaderEffect(s, CONTENT_TEXTURE);
    }
}
