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
// Derived from AOSP frameworks/base/core/java/android/view/animation/AnimationUtils.java @ android-15.0.0_r36

package android.view.animation;

import android.content.Context;
import android.content.res.Resources;
import android.content.res.Resources.NotFoundException;
import android.content.res.Resources.Theme;
import android.content.res.XmlResourceParser;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.InflateException;

import droiduin.Internal;

import java.io.IOException;
import java.util.HashMap;

import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserException;

/**
 * The animation clock and interpolator inflation. While a frame runs, the frame clock locks the
 * animation clock to that frame's time ({@link #lockAnimationClock}), so everything in the frame
 * sees the same time; otherwise it is {@link SystemClock#uptimeMillis}. View animations
 * ({@link Animation} and its XML) are not implemented.
 *
 * <p>Interpolators are immutable, so framework ({@code @android:interpolator}) ones are
 * inflated once per process and shared.
 */
public class AnimationUtils {
    /** Framework interpolators by resource id; app ids are not cached (they can be overlaid). */
    private static final HashMap<Integer, Interpolator> sFrameworkInterpolators = new HashMap<>();

    private static final ThreadLocal<long[]> sAnimationClock =
            ThreadLocal.withInitial(() -> new long[] {-1});

    public AnimationUtils() {
    }

    /**
     * Locks the calling thread's animation clock to {@code frameTimeMillis} until
     * {@link #unlockAnimationClock}. The frame clock calls it around each frame.
     */
    @Internal
    public static void lockAnimationClock(long frameTimeMillis) {
        sAnimationClock.get()[0] = frameTimeMillis;
    }

    @Internal
    public static void unlockAnimationClock() {
        sAnimationClock.get()[0] = -1;
    }

    public static long currentAnimationTimeMillis() {
        final long locked = sAnimationClock.get()[0];
        return locked >= 0 ? locked : SystemClock.uptimeMillis();
    }

    public static long getExpectedPresentationTimeMillis() {
        return currentAnimationTimeMillis();
    }

    public static long getExpectedPresentationTimeNanos() {
        return currentAnimationTimeMillis() * 1_000_000L;
    }

    public static Interpolator loadInterpolator(Context context, int id)
            throws NotFoundException {
        return loadInterpolator(context.getResources(), context.getTheme(), id);
    }

    /** The interpolator resource {@code id} ({@code res/interpolator} or {@code res/anim}). */
    @Internal
    public static Interpolator loadInterpolator(Resources res, Theme theme, int id)
            throws NotFoundException {
        final boolean framework = id >>> 24 == 0x01;
        if (framework) {
            synchronized (sFrameworkInterpolators) {
                final Interpolator cached = sFrameworkInterpolators.get(id);
                if (cached != null) {
                    return cached;
                }
            }
        }
        final Interpolator interpolator;
        try (XmlResourceParser parser = res.getAnimation(id)) {
            interpolator = createInterpolatorFromXml(res, theme, parser);
        } catch (XmlPullParserException | IOException | InflateException ex) {
            throw new NotFoundException(
                    "Can't load animation resource ID #0x" + Integer.toHexString(id), ex);
        }
        if (framework && interpolator != null) {
            synchronized (sFrameworkInterpolators) {
                sFrameworkInterpolators.put(id, interpolator);
            }
        }
        return interpolator;
    }

    private static Interpolator createInterpolatorFromXml(Resources res, Theme theme,
            XmlResourceParser parser) throws XmlPullParserException, IOException {
        BaseInterpolator interpolator = null;
        int type;
        final int depth = parser.getDepth();
        while (((type = parser.next()) != XmlPullParser.END_TAG || parser.getDepth() > depth)
                && type != XmlPullParser.END_DOCUMENT) {
            if (type != XmlPullParser.START_TAG) {
                continue;
            }
            final AttributeSet attrs = parser;
            final String name = parser.getName();
            switch (name) {
                case "linearInterpolator":
                    interpolator = new LinearInterpolator();
                    break;
                case "accelerateInterpolator":
                    interpolator = new AccelerateInterpolator(res, theme, attrs);
                    break;
                case "decelerateInterpolator":
                    interpolator = new DecelerateInterpolator(res, theme, attrs);
                    break;
                case "accelerateDecelerateInterpolator":
                    interpolator = new AccelerateDecelerateInterpolator();
                    break;
                case "cycleInterpolator":
                    interpolator = new CycleInterpolator(res, theme, attrs);
                    break;
                case "anticipateInterpolator":
                    interpolator = new AnticipateInterpolator(res, theme, attrs);
                    break;
                case "overshootInterpolator":
                    interpolator = new OvershootInterpolator(res, theme, attrs);
                    break;
                case "anticipateOvershootInterpolator":
                    interpolator = new AnticipateOvershootInterpolator(res, theme, attrs);
                    break;
                case "bounceInterpolator":
                    interpolator = new BounceInterpolator();
                    break;
                case "pathInterpolator":
                    interpolator = new PathInterpolator(res, theme, attrs);
                    break;
                default:
                    throw new InflateException("Unknown interpolator name: " + name);
            }
        }
        return interpolator;
    }

    // View animations (Animation, LayoutAnimationController) are not implemented yet.
    public static android.view.animation.Animation loadAnimation(android.content.Context p0, int p1) throws android.content.res.Resources.NotFoundException {
        throw new droiduin.NotImplemented("android.view.animation.AnimationUtils#loadAnimation(android.content.Context,int)");
    }
    public static android.view.animation.LayoutAnimationController loadLayoutAnimation(android.content.Context p0, int p1) throws android.content.res.Resources.NotFoundException {
        throw new droiduin.NotImplemented("android.view.animation.AnimationUtils#loadLayoutAnimation(android.content.Context,int)");
    }
    public static android.view.animation.Animation makeInAnimation(android.content.Context p0, boolean p1) {
        throw new droiduin.NotImplemented("android.view.animation.AnimationUtils#makeInAnimation(android.content.Context,boolean)");
    }
    public static android.view.animation.Animation makeInChildBottomAnimation(android.content.Context p0) {
        throw new droiduin.NotImplemented("android.view.animation.AnimationUtils#makeInChildBottomAnimation(android.content.Context)");
    }
    public static android.view.animation.Animation makeOutAnimation(android.content.Context p0, boolean p1) {
        throw new droiduin.NotImplemented("android.view.animation.AnimationUtils#makeOutAnimation(android.content.Context,boolean)");
    }
}
