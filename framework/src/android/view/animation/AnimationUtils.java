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
            interpolator = (BaseInterpolator) newInterpolator(name, res, theme, attrs);
        }
        return interpolator;
    }

    /**
     * A new interpolator for XML tag {@code name}. Typed {@code Object}, as the other makers
     * here: checking each class against a common result type would have the verifier load
     * every interpolator and animation class when this class links, used or not, and each
     * class loaded at startup costs every app's AOT cache.
     */
    private static Object newInterpolator(String name, Resources res, Theme theme,
            AttributeSet attrs) {
        switch (name) {
            case "linearInterpolator":
                return new LinearInterpolator();
            case "accelerateInterpolator":
                return new AccelerateInterpolator(res, theme, attrs);
            case "decelerateInterpolator":
                return new DecelerateInterpolator(res, theme, attrs);
            case "accelerateDecelerateInterpolator":
                return new AccelerateDecelerateInterpolator();
            case "cycleInterpolator":
                return new CycleInterpolator(res, theme, attrs);
            case "anticipateInterpolator":
                return new AnticipateInterpolator(res, theme, attrs);
            case "overshootInterpolator":
                return new OvershootInterpolator(res, theme, attrs);
            case "anticipateOvershootInterpolator":
                return new AnticipateOvershootInterpolator(res, theme, attrs);
            case "bounceInterpolator":
                return new BounceInterpolator();
            case "pathInterpolator":
                return new PathInterpolator(res, theme, attrs);
            default:
                throw new InflateException("Unknown interpolator name: " + name);
        }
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
            anim = (Animation) newAnimation(name, c, attrs);
            if ("set".equals(name)) {
                createAnimationFromXml(c, parser, (AnimationSet) anim, attrs);
            }
            if (parent != null) {
                parent.addAnimation(anim);
            }
        }
        return anim;
    }

    /** A new animation for XML tag {@code name}: see {@link #newInterpolator}. */
    private static Object newAnimation(String name, Context c, AttributeSet attrs) {
        switch (name) {
            case "set":
                return new AnimationSet(c, attrs);
            case "alpha":
                return new AlphaAnimation(c, attrs);
            case "scale":
                return new ScaleAnimation(c, attrs);
            case "rotate":
                return new RotateAnimation(c, attrs);
            case "translate":
                return new TranslateAnimation(c, attrs);
            default:
                // AOSP also has the hidden window-only <cliprect> and <extend>.
                throw new InflateException("Unknown animation name: " + name);
        }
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
            controller = (LayoutAnimationController) newLayoutAnimation(name, c, attrs);
        }
        return controller;
    }

    /** A new layout animation for XML tag {@code name}: see {@link #newInterpolator}. */
    private static Object newLayoutAnimation(String name, Context c, AttributeSet attrs) {
        if ("layoutAnimation".equals(name)) {
            return new LayoutAnimationController(c, attrs);
        } else if ("gridLayoutAnimation".equals(name)) {
            return new GridLayoutAnimationController(c, attrs);
        }
        throw new InflateException("Unknown layout animation name: " + name);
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
