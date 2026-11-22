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
import droiduin.view.PrivateRes;

import java.io.IOException;
import java.util.HashMap;

import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserException;

/**
 * The animation clock and interpolator inflation. While a frame runs, the frame clock locks the
 * animation clock to that frame's time ({@link #lockAnimationClock}), so everything in the frame
 * sees the same time; otherwise it is {@link SystemClock#uptimeMillis}. Also inflates view
 * animations ({@link Animation}, {@link LayoutAnimationController}) from XML.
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

    /** Loads the {@link Animation} resource {@code id} ({@code res/anim}). */
    public static Animation loadAnimation(Context context, int id) throws NotFoundException {
        try (XmlResourceParser parser = context.getResources().getAnimation(id)) {
            return createAnimationFromXml(context, parser, null, parser);
        } catch (XmlPullParserException | IOException ex) {
            throw new NotFoundException(
                    "Can't load animation resource ID #0x" + Integer.toHexString(id), ex);
        }
    }

    private static Animation createAnimationFromXml(Context c, XmlPullParser parser,
            AnimationSet parent, AttributeSet attrs)
            throws XmlPullParserException, IOException, InflateException {
        Animation anim = null;
        int type;
        final int depth = parser.getDepth();
        while (((type = parser.next()) != XmlPullParser.END_TAG || parser.getDepth() > depth)
                && type != XmlPullParser.END_DOCUMENT) {
            if (type != XmlPullParser.START_TAG) {
                continue;
            }
            final String name = parser.getName();
            switch (name) {
                case "set":
                    anim = new AnimationSet(c, attrs);
                    createAnimationFromXml(c, parser, (AnimationSet) anim, attrs);
                    break;
                case "alpha":
                    anim = new AlphaAnimation(c, attrs);
                    break;
                case "scale":
                    anim = new ScaleAnimation(c, attrs);
                    break;
                case "rotate":
                    anim = new RotateAnimation(c, attrs);
                    break;
                case "translate":
                    anim = new TranslateAnimation(c, attrs);
                    break;
                default:
                    // AOSP also has the hidden window-only <cliprect> and <extend>.
                    throw new InflateException("Unknown animation name: " + name);
            }
            if (parent != null) {
                parent.addAnimation(anim);
            }
        }
        return anim;
    }

    /** Loads the {@link LayoutAnimationController} resource {@code id}. */
    public static LayoutAnimationController loadLayoutAnimation(Context context, int id)
            throws NotFoundException {
        try (XmlResourceParser parser = context.getResources().getAnimation(id)) {
            return createLayoutAnimationFromXml(context, parser, parser);
        } catch (XmlPullParserException | IOException | InflateException ex) {
            throw new NotFoundException(
                    "Can't load animation resource ID #0x" + Integer.toHexString(id), ex);
        }
    }

    private static LayoutAnimationController createLayoutAnimationFromXml(Context c,
            XmlPullParser parser, AttributeSet attrs)
            throws XmlPullParserException, IOException, InflateException {
        LayoutAnimationController controller = null;
        int type;
        final int depth = parser.getDepth();
        while (((type = parser.next()) != XmlPullParser.END_TAG || parser.getDepth() > depth)
                && type != XmlPullParser.END_DOCUMENT) {
            if (type != XmlPullParser.START_TAG) {
                continue;
            }
            final String name = parser.getName();
            if ("layoutAnimation".equals(name)) {
                controller = new LayoutAnimationController(c, attrs);
            } else if ("gridLayoutAnimation".equals(name)) {
                controller = new GridLayoutAnimationController(c, attrs);
            } else {
                throw new InflateException("Unknown layout animation name: " + name);
            }
        }
        return controller;
    }

    /** Loads framework animation {@code name}, public or private, started now. */
    private static Animation loadFrameworkAnimation(Context c, String name,
            Interpolator interpolator) {
        final Animation a = loadAnimation(c, PrivateRes.id(c.getResources(), "anim", name));
        a.setInterpolator(interpolator);
        a.setStartTime(currentAnimationTimeMillis());
        return a;
    }

    public static Animation makeInAnimation(Context c, boolean fromLeft) {
        return loadFrameworkAnimation(c, fromLeft ? "slide_in_left" : "slide_in_right",
                new DecelerateInterpolator());
    }

    public static Animation makeOutAnimation(Context c, boolean toRight) {
        return loadFrameworkAnimation(c, toRight ? "slide_out_right" : "slide_out_left",
                new AccelerateInterpolator());
    }

    public static Animation makeInChildBottomAnimation(Context c) {
        return loadFrameworkAnimation(c, "slide_in_child_bottom", new AccelerateInterpolator());
    }
}
