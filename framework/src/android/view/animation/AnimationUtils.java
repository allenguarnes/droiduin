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

/**
 * Animation helpers: the animation clock and interpolators from XML. View animations
 * ({@code loadAnimation}, layout animations) are not implemented.
 */
public class AnimationUtils {
    public AnimationUtils() {
        throw new droiduin.NotImplemented("android.view.animation.AnimationUtils#<init>()");
    }
    public static long currentAnimationTimeMillis() {
        // AOSP uses the Choreographer frame time when inside a frame; uptime otherwise.
        return android.os.SystemClock.uptimeMillis();
    }
    public static long getExpectedPresentationTimeMillis() {
        throw new droiduin.NotImplemented("android.view.animation.AnimationUtils#getExpectedPresentationTimeMillis()");
    }
    public static long getExpectedPresentationTimeNanos() {
        throw new droiduin.NotImplemented("android.view.animation.AnimationUtils#getExpectedPresentationTimeNanos()");
    }
    public static android.view.animation.Animation loadAnimation(android.content.Context p0, int p1) throws android.content.res.Resources.NotFoundException {
        throw new droiduin.NotImplemented("android.view.animation.AnimationUtils#loadAnimation(android.content.Context,int)");
    }
    public static android.view.animation.Interpolator loadInterpolator(android.content.Context p0, int p1) throws android.content.res.Resources.NotFoundException {
        try (android.content.res.XmlResourceParser parser = p0.getResources().getAnimation(p1)) {
            return createInterpolatorFromXml(p0.getResources(), p0.getTheme(), parser);
        } catch (org.xmlpull.v1.XmlPullParserException | java.io.IOException ex) {
            android.content.res.Resources.NotFoundException rnf =
                    new android.content.res.Resources.NotFoundException(
                            "Can't load animation resource ID #0x" + Integer.toHexString(p1));
            rnf.initCause(ex);
            throw rnf;
        }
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

    private static Interpolator createInterpolatorFromXml(
            android.content.res.Resources res, android.content.res.Resources.Theme theme, org.xmlpull.v1.XmlPullParser parser)
            throws org.xmlpull.v1.XmlPullParserException, java.io.IOException {

        BaseInterpolator interpolator = null;

        // Make sure we are on a start tag.
        int type;
        int depth = parser.getDepth();

        while (((type = parser.next()) != org.xmlpull.v1.XmlPullParser.END_TAG || parser.getDepth() > depth)
                && type != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {

            if (type != org.xmlpull.v1.XmlPullParser.START_TAG) {
                continue;
            }

            android.util.AttributeSet attrs = android.util.Xml.asAttributeSet(parser);

            String name = parser.getName();

            if (name.equals("linearInterpolator")) {
                interpolator = new LinearInterpolator();
            } else if (name.equals("accelerateInterpolator")) {
                interpolator = new AccelerateInterpolator(res, theme, attrs);
            } else if (name.equals("decelerateInterpolator")) {
                interpolator = new DecelerateInterpolator(res, theme, attrs);
            } else if (name.equals("accelerateDecelerateInterpolator")) {
                interpolator = new AccelerateDecelerateInterpolator();
            } else if (name.equals("cycleInterpolator")) {
                interpolator = new CycleInterpolator(res, theme, attrs);
            } else if (name.equals("anticipateInterpolator")) {
                interpolator = new AnticipateInterpolator(res, theme, attrs);
            } else if (name.equals("overshootInterpolator")) {
                interpolator = new OvershootInterpolator(res, theme, attrs);
            } else if (name.equals("anticipateOvershootInterpolator")) {
                interpolator = new AnticipateOvershootInterpolator(res, theme, attrs);
            } else if (name.equals("bounceInterpolator")) {
                interpolator = new BounceInterpolator();
            } else if (name.equals("pathInterpolator")) {
                interpolator = new PathInterpolator(res, theme, attrs);
            } else {
                throw new android.view.InflateException("Unknown interpolator name: " + parser.getName());
            }
        }
        return interpolator;
    }
}
